package mod.hilal.saif.android_manifest;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.ByteArrayInputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

/**
 * Full 3-way semantic XML merge for AndroidManifest.xml (base + edited + currentAuto):
 * - Preserves all user additions and edits in {@code editedXml}.
 * - Respects user deletions: anything in {@code baseXml} removed from {@code editedXml}
 *   will NOT be re-added from {@code currentAutoXml}.
 * - Automatically adds new items/attributes generated in {@code currentAutoXml} (absent in {@code baseXml}).
 * - Automatically removes items/attributes that Sketchware Pro removed from {@code currentAutoXml}
 *   as long as the user did not modify them (e.g., unchecking a permission in Permission Manager).
 * - Automatically updates untouched items/attributes when {@code currentAutoXml} changes them.
 */
public final class ManifestXmlMerger {

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    private ManifestXmlMerger() {
    }

    public static String merge(String baseXml, String editedXml, String currentAutoXml) {
        if (editedXml == null || editedXml.trim().isEmpty()) {
            return currentAutoXml != null ? currentAutoXml : "";
        }
        if (currentAutoXml == null || currentAutoXml.trim().isEmpty()) {
            return editedXml;
        }
        if (baseXml == null || baseXml.trim().isEmpty()) {
            return editedXml;
        }

        try {
            Document baseDoc = parseXml(baseXml);
            Document editedDoc = parseXml(editedXml);
            Document autoDoc = parseXml(currentAutoXml);

            Element baseRoot = baseDoc.getDocumentElement();
            Element editedRoot = editedDoc.getDocumentElement();
            Element autoRoot = autoDoc.getDocumentElement();

            if (baseRoot == null || editedRoot == null || autoRoot == null) {
                return editedXml;
            }

            // 1. 3-way merge root <manifest> attributes
            mergeAttributes(baseRoot, editedRoot, autoRoot);

            // 2. 3-way merge top-level children of <manifest> (permissions, queries, uses-feature, application, etc.)
            mergeChildren(editedDoc, baseRoot, editedRoot, autoRoot, true);

            return serializeXml(editedDoc);
        } catch (Exception e) {
            return editedXml;
        }
    }

    private static void mergeAttributes(Element baseEl, Element editedEl, Element autoEl) {
        Map<String, AttrInfo> baseAttrs = collectAttributes(baseEl);
        Map<String, AttrInfo> editedAttrs = collectAttributes(editedEl);
        Map<String, AttrInfo> autoAttrs = collectAttributes(autoEl);

        // A. Handle additions and updates from currentAuto
        for (Map.Entry<String, AttrInfo> entry : autoAttrs.entrySet()) {
            String key = entry.getKey();
            AttrInfo autoAttr = entry.getValue();
            AttrInfo baseAttr = baseAttrs.get(key);
            AttrInfo editedAttr = editedAttrs.get(key);

            if (editedAttr == null) {
                // Absent in user's edited XML: only add if absent in base (newly auto-added).
                if (baseAttr == null) {
                    setAttribute(editedEl, autoAttr);
                }
            } else if (baseAttr != null
                    && editedAttr.value.equals(baseAttr.value)
                    && !autoAttr.value.equals(baseAttr.value)) {
                // User never modified this attribute, and auto-generator updated it.
                setAttribute(editedEl, autoAttr);
            }
        }

        // B. Handle removals by Sketchware Pro: if attr was in base, unchanged in edited,
        //    and removed from currentAuto -> remove it from editedEl.
        for (Map.Entry<String, AttrInfo> entry : editedAttrs.entrySet()) {
            String key = entry.getKey();
            if (!autoAttrs.containsKey(key)) {
                AttrInfo baseAttr = baseAttrs.get(key);
                AttrInfo editedAttr = entry.getValue();
                if (baseAttr != null && editedAttr.value.equals(baseAttr.value)) {
                    removeAttribute(editedEl, editedAttr);
                }
            }
        }
    }

    private static void mergeChildren(Document editedDoc, Element baseParent, Element editedParent, Element autoParent, boolean recurseApplication) {
        List<Element> baseChildren = getChildElements(baseParent);
        List<Element> editedChildren = getChildElements(editedParent);
        List<Element> autoChildren = getChildElements(autoParent);

        Map<String, Element> baseMap = new HashMap<>();
        for (Element el : baseChildren) {
            baseMap.putIfAbsent(elementKey(el), el);
        }

        Map<String, Element> editedMap = new HashMap<>();
        for (Element el : editedChildren) {
            editedMap.putIfAbsent(elementKey(el), el);
        }

        Map<String, Element> autoMap = new HashMap<>();
        for (Element el : autoChildren) {
            autoMap.putIfAbsent(elementKey(el), el);
        }

        // A. Remove elements that Sketchware Pro removed from currentAuto,
        //    ONLY if the user never modified them (identical to base).
        for (Element editedChild : editedChildren) {
            String key = elementKey(editedChild);
            if (!autoMap.containsKey(key)) {
                Element baseChild = baseMap.get(key);
                if (baseChild != null && canonicalSignature(editedChild).equals(canonicalSignature(baseChild))) {
                    editedParent.removeChild(editedChild);
                    editedMap.remove(key);
                }
            }
        }

        // B. Merge additions, updates, and nested <application> children from currentAuto
        Set<String> addedKeys = new HashSet<>();
        for (Element autoChild : autoChildren) {
            String key = elementKey(autoChild);
            Element baseChild = baseMap.get(key);
            Element editedChild = editedMap.get(key);

            if (editedChild != null) {
                if (recurseApplication && "application".equals(autoChild.getTagName()) && baseChild != null) {
                    mergeAttributes(baseChild, editedChild, autoChild);
                    mergeChildren(editedDoc, baseChild, editedChild, autoChild, false);
                } else if (baseChild != null) {
                    String baseSig = canonicalSignature(baseChild);
                    String editedSig = canonicalSignature(editedChild);
                    String autoSig = canonicalSignature(autoChild);
                    if (editedSig.equals(baseSig) && !autoSig.equals(baseSig)) {
                        // User never touched this element, and Sketchware Pro updated it -> apply update
                        Node imported = editedDoc.importNode(autoChild, true);
                        editedParent.replaceChild(imported, editedChild);
                    } else {
                        // User modified this element -> preserve their edits, only merge untouched/new attributes
                        mergeAttributes(baseChild, editedChild, autoChild);
                    }
                }
            } else {
                // Element does not exist in user's edited XML:
                // Only merge it in if it was NOT present in base (newly auto-generated by Sketchware Pro).
                if (baseChild == null && addedKeys.add(key)) {
                    Node imported = editedDoc.importNode(autoChild, true);
                    insertBeforeApplicationIfManifestChild(editedParent, imported, recurseApplication);
                }
            }
        }
    }

    private static void insertBeforeApplicationIfManifestChild(Element parent, Node newChild, boolean isManifestRoot) {
        if (isManifestRoot && newChild instanceof Element && !"application".equals(((Element) newChild).getTagName())) {
            for (Element child : getChildElements(parent)) {
                if ("application".equals(child.getTagName())) {
                    parent.insertBefore(newChild, child);
                    return;
                }
            }
        }
        parent.appendChild(newChild);
    }

    private static String elementKey(Element el) {
        String tag = el.getTagName();
        if ("application".equals(tag) || "uses-sdk".equals(tag)) {
            return tag;
        }
        String androidName = el.getAttributeNS(ANDROID_NS, "name");
        if (androidName == null || androidName.isEmpty()) {
            androidName = el.getAttribute("android:name");
        }
        if (androidName != null && !androidName.isEmpty()) {
            return tag + "|name=" + androidName;
        }
        String glEsVersion = el.getAttributeNS(ANDROID_NS, "glEsVersion");
        if (glEsVersion == null || glEsVersion.isEmpty()) {
            glEsVersion = el.getAttribute("android:glEsVersion");
        }
        if (glEsVersion != null && !glEsVersion.isEmpty()) {
            return tag + "|gl=" + glEsVersion;
        }
        return tag + "|sig=" + canonicalSignature(el);
    }

    private static String canonicalSignature(Element el) {
        StringBuilder sb = new StringBuilder();
        sb.append('<').append(el.getTagName());
        NamedNodeMap attrs = el.getAttributes();
        List<String> attrList = new ArrayList<>();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node a = attrs.item(i);
            attrList.add(a.getNodeName() + "=" + a.getNodeValue());
        }
        attrList.sort(String::compareTo);
        for (String s : attrList) {
            sb.append(' ').append(s);
        }
        sb.append('>');
        for (Element child : getChildElements(el)) {
            sb.append(canonicalSignature(child));
        }
        sb.append("</").append(el.getTagName()).append('>');
        return sb.toString();
    }

    private static List<Element> getChildElements(Element parent) {
        List<Element> list = new ArrayList<>();
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n instanceof Element) {
                list.add((Element) n);
            }
        }
        return list;
    }

    private static Map<String, AttrInfo> collectAttributes(Element el) {
        Map<String, AttrInfo> map = new LinkedHashMap<>();
        NamedNodeMap attrs = el.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node a = attrs.item(i);
            String ns = a.getNamespaceURI();
            String local = a.getLocalName() != null ? a.getLocalName() : a.getNodeName();
            String key = (ns != null ? ns + ":" : "") + local;
            map.put(key, new AttrInfo(ns, local, a.getNodeName(), a.getNodeValue()));
        }
        return map;
    }

    private static void setAttribute(Element el, AttrInfo info) {
        if (info.namespaceUri != null) {
            el.setAttributeNS(info.namespaceUri, info.qualifiedName, info.value);
        } else {
            el.setAttribute(info.qualifiedName, info.value);
        }
    }

    private static void removeAttribute(Element el, AttrInfo info) {
        if (info.namespaceUri != null) {
            el.removeAttributeNS(info.namespaceUri, info.localName);
        } else {
            el.removeAttribute(info.qualifiedName);
        }
    }

    private static Document parseXml(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        return builder.parse(new InputSource(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))));
    }

    private static String serializeXml(Document doc) throws Exception {
        stripBlankTextNodes(doc.getDocumentElement());
        Transformer transformer = TransformerFactory.newInstance().newTransformer();
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "4");
        StringWriter writer = new StringWriter();
        transformer.transform(new DOMSource(doc), new StreamResult(writer));
        return writer.toString().trim();
    }

    private static void stripBlankTextNodes(Node node) {
        NodeList children = node.getChildNodes();
        for (int i = children.getLength() - 1; i >= 0; i--) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.TEXT_NODE && child.getTextContent().trim().isEmpty()) {
                node.removeChild(child);
            } else if (child.getNodeType() == Node.ELEMENT_NODE) {
                stripBlankTextNodes(child);
            }
        }
    }

    private static final class AttrInfo {
        final String namespaceUri;
        final String localName;
        final String qualifiedName;
        final String value;

        AttrInfo(String namespaceUri, String localName, String qualifiedName, String value) {
            this.namespaceUri = namespaceUri;
            this.localName = localName;
            this.qualifiedName = qualifiedName;
            this.value = value;
        }
    }
}
