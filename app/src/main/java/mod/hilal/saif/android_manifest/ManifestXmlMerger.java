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
 * Performs a 3-way semantic XML merge for AndroidManifest.xml:
 * - Preserves all user additions and edits in {@code editedXml}.
 * - Respects user deletions: anything present in {@code baseXml} but removed from {@code editedXml}
 *   will NOT be re-added even if it still exists in {@code currentAutoXml}.
 * - Automatically merges newly auto-generated attributes and elements from {@code currentAutoXml}
 *   that were not present in {@code baseXml}.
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
            // Without a recorded baseline, treat currentAutoXml as the baseline so user edits stay intact.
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

            // 1. Merge root <manifest> attributes
            mergeAttributes(baseRoot, editedRoot, autoRoot);

            // 2. Merge top-level children of <manifest> (permissions, queries, uses-feature, application, etc.)
            mergeChildren(editedDoc, baseRoot, editedRoot, autoRoot, true);

            return serializeXml(editedDoc);
        } catch (Exception e) {
            // If user saved non-well-formed XML, fall back safely without crashing build
            return editedXml;
        }
    }

    private static void mergeAttributes(Element baseEl, Element editedEl, Element autoEl) {
        Map<String, AttrInfo> baseAttrs = collectAttributes(baseEl);
        Map<String, AttrInfo> editedAttrs = collectAttributes(editedEl);
        Map<String, AttrInfo> autoAttrs = collectAttributes(autoEl);

        for (Map.Entry<String, AttrInfo> entry : autoAttrs.entrySet()) {
            String key = entry.getKey();
            AttrInfo autoAttr = entry.getValue();
            AttrInfo baseAttr = baseAttrs.get(key);
            AttrInfo editedAttr = editedAttrs.get(key);

            if (editedAttr == null) {
                // Absent in user's edited XML:
                // Only add if it was NOT in base (meaning Sketchware Pro newly auto-added it).
                // If it WAS in base, the user intentionally deleted it -> do NOT re-add.
                if (baseAttr == null) {
                    setAttribute(editedEl, autoAttr);
                }
            } else if (baseAttr != null
                    && editedAttr.value.equals(baseAttr.value)
                    && !autoAttr.value.equals(baseAttr.value)) {
                // User never modified this attribute, and auto-generator updated its value
                setAttribute(editedEl, autoAttr);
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

        // Track keys already handled so duplicate auto entries aren't added twice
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
                    // For matched component elements (e.g. activity/service/receiver/provider),
                    // merge only newly auto-added attributes while respecting user edits & deletions.
                    mergeAttributes(baseChild, editedChild, autoChild);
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
            map.put(key, new AttrInfo(ns, a.getNodeName(), a.getNodeValue()));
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
        final String qualifiedName;
        final String value;

        AttrInfo(String namespaceUri, String qualifiedName, String value) {
            this.namespaceUri = namespaceUri;
            this.qualifiedName = qualifiedName;
            this.value = value;
        }
    }
}
