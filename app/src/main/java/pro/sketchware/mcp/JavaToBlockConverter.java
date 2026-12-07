package pro.sketchware.mcp;

import com.besome.sketch.beans.BlockBean;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.expr.AssignExpr;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.BooleanLiteralExpr;
import com.github.javaparser.ast.expr.CastExpr;
import com.github.javaparser.ast.expr.DoubleLiteralExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.IntegerLiteralExpr;
import com.github.javaparser.ast.expr.LongLiteralExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.UnaryExpr;
import com.github.javaparser.ast.stmt.BlockStmt;
import com.github.javaparser.ast.stmt.BreakStmt;
import com.github.javaparser.ast.stmt.ExpressionStmt;
import com.github.javaparser.ast.stmt.IfStmt;
import com.github.javaparser.ast.stmt.Statement;
import com.github.javaparser.ast.stmt.WhileStmt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import a.a.a.eC;
import a.a.a.jC;
import mod.agus.jcoderz.handle.component.ReturnMoreblockManager;

/**
 * Smart AST-based Java-to-Blocks converter powered by JavaParser 17.
 * <ul>
 *   <li>Recognizes standard Sketchware statements/expressions ({@code if/else}, {@code while(true)},
 *       {@code break}, {@code Toast}/{@code SketchwareUtil.showMessage}, {@code finish()},
 *       {@code setTitle}, {@code setText}, {@code setVisibility}, {@code x++}/{@code x--},
 *       {@code x = expr}, {@code map.put/remove/clear}, {@code list.clear/remove}, math &amp; boolean
 *       operators, and custom block calls) and converts them into real visual {@link BlockBean}s.</li>
 *   <li>Automatically falls back to {@code addSourceDirectly} for any Java code without a built-in block.</li>
 *   <li>Automatically converts any {@code MethodDeclaration} written in Direct Java Edit into a real
 *       MoreBlock (Custom Block) registered in {@link eC} with its body also converted to blocks!</li>
 * </ul>
 */
public final class JavaToBlockConverter {

    private final JavaParser parser;
    private int nextId;
    private final Map<String, String> knownMoreBlockSpecs = new HashMap<>();

    public JavaToBlockConverter(int startingBlockId) {
        ParserConfiguration cfg = new ParserConfiguration();
        cfg.setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_17);
        this.parser = new JavaParser(cfg);
        this.nextId = Math.max(10, startingBlockId);
    }

    public int getNextId() {
        return nextId;
    }

    /**
     * Parses raw Java text containing statements and/or method declarations, registers any methods
     * as MoreBlocks in {@code scId / activityJavaName}, and returns the converted top-level
     * {@link BlockBean} list for the current event.
     */
    public ArrayList<BlockBean> convertJavaChunk(
            String rawJava,
            String scId,
            String activityJavaName,
            List<String> createdMoreBlockNames
    ) {
        ArrayList<BlockBean> out = new ArrayList<>();
        if (rawJava == null || rawJava.trim().isEmpty()) return out;

        // First: try parsing as class members (handles method declarations written directly)
        String wrappedAsMembers = "class _SwDummy {\n" + rawJava + "\n}";
        ParseResult<CompilationUnit> memberRes = parser.parse(wrappedAsMembers);
        if (memberRes.isSuccessful() && memberRes.getResult().isPresent()) {
            CompilationUnit cu = memberRes.getResult().get();
            ClassOrInterfaceDeclaration cls = cu.getClassByName("_SwDummy").orElse(null);
            if (cls != null && !cls.getMethods().isEmpty()) {
                for (MethodDeclaration md : cls.getMethods()) {
                    registerMethodAsMoreBlock(md, scId, activityJavaName, createdMoreBlockNames);
                }
                // Any non-method residual code? Fall through only if there are statements outside methods
                return out;
            }
        }

        // Second: try parsing inside a method body (handles statements + local blocks)
        // Also strip any method declarations if mixed with statements
        String statementsOnly = extractMethodsIfMixed(rawJava, scId, activityJavaName, createdMoreBlockNames);
        if (statementsOnly.trim().isEmpty()) {
            return out;
        }

        String wrappedAsBody = "class _SwDummy {\n  void _run() {\n" + statementsOnly + "\n  }\n}";
        ParseResult<CompilationUnit> bodyRes = parser.parse(wrappedAsBody);
        if (bodyRes.isSuccessful() && bodyRes.getResult().isPresent()) {
            CompilationUnit cu = bodyRes.getResult().get();
            MethodDeclaration md = cu.findFirst(MethodDeclaration.class).orElse(null);
            if (md != null && md.getBody().isPresent()) {
                convertStatementList(md.getBody().get().getStatements(), out);
                return out;
            }
        }

        // Fallback: unparseable fragment -> single addSourceDirectly block
        out.add(createAsdBlock(statementsOnly.trim()));
        return out;
    }

    /**
     * Converts ONLY statements (used by {@link EventBlockCodeMerger} for newly added/edited chunks).
     */
    public ArrayList<BlockBean> convertStatementsOnly(String rawJava) {
        ArrayList<BlockBean> out = new ArrayList<>();
        if (rawJava == null || rawJava.trim().isEmpty()) return out;

        String wrapped = "class _SwDummy {\n  void _run() {\n" + rawJava + "\n  }\n}";
        ParseResult<CompilationUnit> res = parser.parse(wrapped);
        if (res.isSuccessful() && res.getResult().isPresent()) {
            MethodDeclaration md = res.getResult().get().findFirst(MethodDeclaration.class).orElse(null);
            if (md != null && md.getBody().isPresent()) {
                convertStatementList(md.getBody().get().getStatements(), out);
                return out;
            }
        }
        out.add(createAsdBlock(rawJava.trim()));
        return out;
    }

    private String extractMethodsIfMixed(
            String rawJava,
            String scId,
            String activityJavaName,
            List<String> createdMoreBlockNames
    ) {
        if (scId == null || activityJavaName == null) return rawJava;
        // Quick heuristic: if there are no method-like signatures, return verbatim
        if (!rawJava.contains("void ") && !rawJava.contains("public ") && !rawJava.contains("private ")) {
            return rawJava;
        }
        StringBuilder remaining = new StringBuilder();
        StringBuilder methodBuf = new StringBuilder();
        int braceDepth = 0;
        boolean inMethod = false;

        for (String line : rawJava.replace("\r\n", "\n").split("\n", -1)) {
            String trimmed = line.trim();
            if (!inMethod && braceDepth == 0 && looksLikeMethodHeader(trimmed)) {
                inMethod = true;
                methodBuf.setLength(0);
            }
            if (inMethod) {
                methodBuf.append(line).append("\n");
                braceDepth += countChar(line, '{') - countChar(line, '}');
                if (braceDepth <= 0 && line.contains("}")) {
                    braceDepth = 0;
                    inMethod = false;
                    String mSrc = methodBuf.toString();
                    ParseResult<CompilationUnit> mRes = parser.parse("class _SwDummy {\n" + mSrc + "\n}");
                    if (mRes.isSuccessful() && mRes.getResult().isPresent()) {
                        List<MethodDeclaration> methods = mRes.getResult().get().findAll(MethodDeclaration.class);
                        if (!methods.isEmpty()) {
                            for (MethodDeclaration md : methods) {
                                registerMethodAsMoreBlock(md, scId, activityJavaName, createdMoreBlockNames);
                            }
                            continue;
                        }
                    }
                    remaining.append(mSrc);
                }
            } else {
                remaining.append(line).append("\n");
            }
        }
        if (inMethod && methodBuf.length() > 0) {
            remaining.append(methodBuf);
        }
        return remaining.toString();
    }

    private void registerMethodAsMoreBlock(
            MethodDeclaration md,
            String scId,
            String activityJavaName,
            List<String> createdMoreBlockNames
    ) {
        if (scId == null || activityJavaName == null) return;
        String rawName = md.getNameAsString();
        String cleanName = rawName.startsWith("_") && rawName.length() > 1 ? rawName.substring(1) : rawName;
        cleanName = cleanName.replaceAll("[^a-zA-Z0-9_]", "_");

        StringBuilder spec = new StringBuilder(cleanName);
        for (Parameter p : md.getParameters()) {
            String pType = p.getType().asString();
            String pName = p.getNameAsString();
            if (pName.startsWith("_") && pName.length() > 1) pName = pName.substring(1);
            if (pType.equals("boolean") || pType.equals("Boolean")) {
                spec.append(" %b.").append(pName);
            } else if (pType.equals("int") || pType.equals("double") || pType.equals("float") || pType.equals("long")) {
                spec.append(" %d.").append(pName);
            } else {
                spec.append(" %s.").append(pName);
            }
        }

        String specStr = spec.toString();
        String moreBlockName = ReturnMoreblockManager.getMbNameWithTypeFromSpec(specStr);
        knownMoreBlockSpecs.put(rawName, specStr);
        knownMoreBlockSpecs.put(cleanName, specStr);

        eC ec = jC.a(scId);
        ec.a(activityJavaName, moreBlockName, specStr);

        ArrayList<BlockBean> bodyBlocks = new ArrayList<>();
        if (md.getBody().isPresent()) {
            int savedNextId = nextId;
            nextId = 10;
            convertStatementList(md.getBody().get().getStatements(), bodyBlocks);
            nextId = Math.max(savedNextId, nextId);
        }
        ec.a(activityJavaName, moreBlockName + "_moreBlock", bodyBlocks);
        if (createdMoreBlockNames != null && !createdMoreBlockNames.contains(cleanName)) {
            createdMoreBlockNames.add(cleanName);
        }
    }

    /**
     * Converts a list of AST statements into a linked {@code nextBlock} chain in {@code out}.
     * Returns the root {@link BlockBean} of this chain, or {@code null} if empty.
     */
    private BlockBean convertStatementList(List<Statement> stmts, ArrayList<BlockBean> out) {
        BlockBean first = null;
        BlockBean prev = null;
        for (Statement st : stmts) {
            BlockBean root = convertStatement(st, out);
            if (root == null) continue;
            if (first == null) first = root;
            if (prev != null) {
                prev.nextBlock = Integer.parseInt(root.id);
            }
            prev = root;
        }
        return first;
    }

    private BlockBean convertStatement(Statement st, ArrayList<BlockBean> out) {
        // 1. if / if-else
        if (st instanceof IfStmt ifStmt) {
            boolean hasElse = ifStmt.getElseStmt().isPresent();
            BlockBean b = new BlockBean(
                    allocId(),
                    hasElse ? "if %b then else" : "if %b then",
                    hasElse ? "e" : "c",
                    "",
                    hasElse ? "ifElse" : "if"
            );
            out.add(b);
            b.parameters.add(convertExprToParam(ifStmt.getCondition(), "b", out));

            List<Statement> thenStmts = unwrapBlock(ifStmt.getThenStmt());
            BlockBean thenRoot = convertStatementList(thenStmts, out);
            if (thenRoot != null) b.subStack1 = Integer.parseInt(thenRoot.id);

            if (hasElse) {
                List<Statement> elseStmts = unwrapBlock(ifStmt.getElseStmt().get());
                BlockBean elseRoot = convertStatementList(elseStmts, out);
                if (elseRoot != null) b.subStack2 = Integer.parseInt(elseRoot.id);
            }
            return b;
        }

        // 2. while (true) -> forever
        if (st instanceof WhileStmt ws && ws.getCondition() instanceof BooleanLiteralExpr ble && ble.getValue()) {
            BlockBean b = new BlockBean(allocId(), "forever", "c", "", "forever");
            out.add(b);
            BlockBean bodyRoot = convertStatementList(unwrapBlock(ws.getBody()), out);
            if (bodyRoot != null) b.subStack1 = Integer.parseInt(bodyRoot.id);
            return b;
        }

        // 3. break;
        if (st instanceof BreakStmt) {
            BlockBean b = new BlockBean(allocId(), "break", "f", "", "break");
            out.add(b);
            return b;
        }

        // 4. Nested BlockStmt { ... } -> unwrap or ASD
        if (st instanceof BlockStmt bs) {
            return convertStatementList(bs.getStatements(), out);
        }

        // 5. Expression statements
        if (st instanceof ExpressionStmt es) {
            Expression expr = es.getExpression();

            // 5a. x++ / x--
            if (expr instanceof UnaryExpr ue && ue.getExpression() instanceof NameExpr ne) {
                if (ue.getOperator() == UnaryExpr.Operator.POSTFIX_INCREMENT
                        || ue.getOperator() == UnaryExpr.Operator.PREFIX_INCREMENT) {
                    BlockBean b = new BlockBean(allocId(), "%m.varInt increase 1", " ", "", "increaseInt");
                    b.parameters.add(ne.getNameAsString());
                    out.add(b);
                    return b;
                }
                if (ue.getOperator() == UnaryExpr.Operator.POSTFIX_DECREMENT
                        || ue.getOperator() == UnaryExpr.Operator.PREFIX_DECREMENT) {
                    BlockBean b = new BlockBean(allocId(), "%m.varInt decrease 1", " ", "", "decreaseInt");
                    b.parameters.add(ne.getNameAsString());
                    out.add(b);
                    return b;
                }
            }

            // 5b. Assignment: var = value;
            if (expr instanceof AssignExpr ae && ae.getOperator() == AssignExpr.Operator.ASSIGN
                    && ae.getTarget() instanceof NameExpr target) {
                Expression val = ae.getValue();
                if (val instanceof BooleanLiteralExpr) {
                    BlockBean b = new BlockBean(allocId(), "set %m.varBool to %b", " ", "", "setVarBoolean");
                    out.add(b);
                    b.parameters.add(target.getNameAsString());
                    b.parameters.add(convertExprToParam(val, "b", out));
                    return b;
                }
                if (val instanceof IntegerLiteralExpr || val instanceof DoubleLiteralExpr || val instanceof LongLiteralExpr) {
                    BlockBean b = new BlockBean(allocId(), "set %m.varInt to %d", " ", "", "setVarInt");
                    out.add(b);
                    b.parameters.add(target.getNameAsString());
                    b.parameters.add(convertExprToParam(val, "d", out));
                    return b;
                }
                if (val instanceof StringLiteralExpr) {
                    BlockBean b = new BlockBean(allocId(), "set %m.varStr to %s", " ", "", "setVarString");
                    out.add(b);
                    b.parameters.add(target.getNameAsString());
                    b.parameters.add(convertExprToParam(val, "s", out));
                    return b;
                }
            }

            // 5c. Method calls
            if (expr instanceof MethodCallExpr mc) {
                BlockBean callBlock = tryConvertMethodCall(mc, out);
                if (callBlock != null) return callBlock;
            }
        }

        // Fallback: anything without a matching visual block becomes addSourceDirectly
        BlockBean asd = createAsdBlock(st.toString().trim());
        out.add(asd);
        return asd;
    }

    private BlockBean tryConvertMethodCall(MethodCallExpr mc, ArrayList<BlockBean> out) {
        String name = mc.getNameAsString();
        String scope = mc.getScope().map(Expression::toString).orElse("");

        // SketchwareUtil.showMessage(getApplicationContext(), msg);
        if (name.equals("showMessage") && scope.contains("SketchwareUtil") && mc.getArguments().size() == 2) {
            BlockBean b = new BlockBean(allocId(), "toast %s", " ", "", "doToast");
            out.add(b);
            b.parameters.add(convertExprToParam(mc.getArgument(1), "s", out));
            return b;
        }

        // Toast.makeText(ctx, msg, Toast.LENGTH_*).show();
        if (name.equals("show") && mc.getScope().isPresent() && mc.getScope().get() instanceof MethodCallExpr inner) {
            if (inner.getNameAsString().equals("makeText") && inner.getArguments().size() >= 2) {
                BlockBean b = new BlockBean(allocId(), "toast %s", " ", "", "doToast");
                out.add(b);
                b.parameters.add(convertExprToParam(inner.getArgument(1), "s", out));
                return b;
            }
        }

        // finish();
        if (name.equals("finish") && scope.isEmpty() && mc.getArguments().isEmpty()) {
            BlockBean b = new BlockBean(allocId(), "finishActivity", " ", "", "finishActivity");
            out.add(b);
            return b;
        }

        // setTitle(title);
        if (name.equals("setTitle") && scope.isEmpty() && mc.getArguments().size() == 1) {
            BlockBean b = new BlockBean(allocId(), "setTitle %s", " ", "", "setTitle");
            out.add(b);
            b.parameters.add(convertExprToParam(mc.getArgument(0), "s", out));
            return b;
        }

        // view.setText(str);
        if (name.equals("setText") && !scope.isEmpty() && mc.getArguments().size() == 1) {
            BlockBean b = new BlockBean(allocId(), "%m.textview setText %s", " ", "", "setText");
            out.add(b);
            b.parameters.add(scope);
            b.parameters.add(convertExprToParam(mc.getArgument(0), "s", out));
            return b;
        }

        // view.setVisibility(View.VISIBLE / GONE / INVISIBLE);
        if (name.equals("setVisibility") && !scope.isEmpty() && mc.getArguments().size() == 1) {
            String visArg = mc.getArgument(0).toString();
            if (visArg.startsWith("View.")) {
                visArg = visArg.substring("View.".length());
            }
            if (visArg.equals("VISIBLE") || visArg.equals("INVISIBLE") || visArg.equals("GONE")) {
                BlockBean b = new BlockBean(allocId(), "%m.view setVisibility %m.visible", " ", "", "setVisible");
                out.add(b);
                b.parameters.add(scope);
                b.parameters.add(visArg);
                return b;
            }
        }

        // map.put(k, v);
        if (name.equals("put") && !scope.isEmpty() && mc.getArguments().size() == 2) {
            BlockBean b = new BlockBean(allocId(), "%m.map put key %s value %s", " ", "", "mapPut");
            out.add(b);
            b.parameters.add(scope);
            b.parameters.add(convertExprToParam(mc.getArgument(0), "s", out));
            b.parameters.add(convertExprToParam(mc.getArgument(1), "s", out));
            return b;
        }

        // map.remove(k);
        if (name.equals("remove") && !scope.isEmpty() && mc.getArguments().size() == 1
                && mc.getArgument(0) instanceof StringLiteralExpr) {
            BlockBean b = new BlockBean(allocId(), "%m.map remove key %s", " ", "", "mapRemoveKey");
            out.add(b);
            b.parameters.add(scope);
            b.parameters.add(convertExprToParam(mc.getArgument(0), "s", out));
            return b;
        }

        // Custom MoreBlock call: _methodName(...) or methodName(...) registered in this session
        String spec = knownMoreBlockSpecs.get(name);
        if (spec != null && scope.isEmpty()) {
            BlockBean b = new BlockBean(allocId(), spec, " ", "", "definedFunc");
            out.add(b);
            for (Expression arg : mc.getArguments()) {
                b.parameters.add(convertExprToParam(arg, "s", out));
            }
            return b;
        }

        return null;
    }

    /**
     * Converts an expression into either a direct parameter string or a nested {@code @id}
     * expression {@link BlockBean} added to {@code out}.
     */
    private String convertExprToParam(Expression expr, String expectedType, ArrayList<BlockBean> out) {
        if (expr instanceof EnclosedExpr ee) {
            return convertExprToParam(ee.getInner(), expectedType, out);
        }
        if (expr instanceof StringLiteralExpr sle) {
            return sle.asString();
        }
        if (expr instanceof IntegerLiteralExpr ile) {
            return ile.getValue();
        }
        if (expr instanceof DoubleLiteralExpr dle) {
            return dle.getValue();
        }
        if (expr instanceof LongLiteralExpr lle) {
            return lle.getValue().replace("L", "").replace("l", "");
        }
        if (expr instanceof BooleanLiteralExpr ble) {
            BlockBean b = new BlockBean(allocId(), ble.getValue() ? "true" : "false", "b", "", ble.getValue() ? "true" : "false");
            out.add(b);
            return "@" + b.id;
        }
        if (expr instanceof UnaryExpr ue && ue.getOperator() == UnaryExpr.Operator.LOGICAL_COMPLEMENT) {
            BlockBean b = new BlockBean(allocId(), "not %b", "b", "", "not");
            out.add(b);
            b.parameters.add(convertExprToParam(ue.getExpression(), "b", out));
            return "@" + b.id;
        }
        if (expr instanceof BinaryExpr be) {
            String op = null;
            String spec = null;
            String retType = "b";
            switch (be.getOperator()) {
                case EQUALS:
                    op = "="; spec = "%d = %d"; retType = "b"; break;
                case GREATER:
                    op = ">"; spec = "%d > %d"; retType = "b"; break;
                case LESS:
                    op = "<"; spec = "%d < %d"; retType = "b"; break;
                case AND:
                    op = "&&"; spec = "%b and %b"; retType = "b"; break;
                case OR:
                    op = "||"; spec = "%b or %b"; retType = "b"; break;
                case PLUS:
                    if (!expectedType.equals("s")) {
                        op = "+"; spec = "%d + %d"; retType = "d";
                    }
                    break;
                case MINUS:
                    op = "-"; spec = "%d - %d"; retType = "d"; break;
                case MULTIPLY:
                    op = "*"; spec = "%d * %d"; retType = "d"; break;
                case DIVIDE:
                    op = "/"; spec = "%d / %d"; retType = "d"; break;
                case REMAINDER:
                    op = "%"; spec = "%d % %d"; retType = "d"; break;
                default:
                    break;
            }
            if (op != null) {
                BlockBean b = new BlockBean(allocId(), spec, retType, "", op);
                out.add(b);
                String childType = retType;
                b.parameters.add(convertExprToParam(be.getLeft(), childType, out));
                b.parameters.add(convertExprToParam(be.getRight(), childType, out));
                return "@" + b.id;
            }
        }
        if (expr instanceof CastExpr ce && ce.getType().asString().equals("int")) {
            return convertExprToParam(ce.getExpression(), expectedType, out);
        }
        if (expr instanceof FieldAccessExpr || expr instanceof NameExpr) {
            return expr.toString();
        }
        return expr.toString();
    }

    private BlockBean createAsdBlock(String code) {
        BlockBean asd = new BlockBean(
                allocId(),
                "add source directly %s.inputOnly",
                " ",
                "",
                "addSourceDirectly"
        );
        asd.parameters.add(code);
        return asd;
    }

    private static List<Statement> unwrapBlock(Statement st) {
        if (st instanceof BlockStmt bs) return bs.getStatements();
        List<Statement> single = new ArrayList<>(1);
        single.add(st);
        return single;
    }

    private static boolean looksLikeMethodHeader(String trimmed) {
        return trimmed.endsWith("{")
                && trimmed.contains("(")
                && trimmed.contains(")")
                && !trimmed.startsWith("if")
                && !trimmed.startsWith("else")
                && !trimmed.startsWith("for")
                && !trimmed.startsWith("while")
                && !trimmed.startsWith("switch")
                && !trimmed.startsWith("try")
                && !trimmed.startsWith("catch");
    }

    private static int countChar(String s, char ch) {
        int c = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == ch) c++;
        }
        return c;
    }

    private String allocId() {
        return String.valueOf(nextId++);
    }
}
