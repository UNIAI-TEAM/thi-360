package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

/**
 * Every place of the exam module that reads a group's {@code questionCount}, {@code setCount} or {@code setSize}
 * (plan B5): a {@code QuestionBlock} getter whose receiver javac attributes to {@code QuestionBlock}, or a string
 * literal equal to one of the three keys that is not the first argument of a JSON write. Each reading method needs an
 * entry of {@code exam/block-count-readers.json}: (b) configuration, (c) carries a solved count, (p) the closed set of
 * canonical implementations below, (a) a result read only with {@code until} of a task that has not merged yet.
 */
class BlockCountReadersTest {
    private static final Path SOURCES = Path.of("src/main/java");
    private static final String SCANNED = "vn/unicom/thi360/exam/";
    private static final String ALLOWLIST = "/exam/block-count-readers.json";
    private static final String CANARY = "/exam/block-count-readers-canary/";
    private static final String BLOCK = "vn.unicom.thi360.exam.domain.QuestionBlock";
    private static final Set<String> FIELDS = Set.of("questionCount", "setCount", "setSize");
    private static final Set<String> WRITES = Set.of("put", "putNull", "putObject", "putArray", "set", "remove");
    private static final String BLOCK_COUNTS = "vn/unicom/thi360/exam/domain/BlockCounts.java";
    private static final String LITERATURE = "vn/unicom/thi360/exam/application/LiteratureScale.java";

    /**
     * Kind (p), closed (plan B5): written here, never read from the allowlist, so no later change can add to it. T1
     * created no private {@code BlockCounts} function that reads the three fields; {@code rowForm} and {@code setForm}
     * only compare them with null and are (b).
     */
    private static final Set<Site> CANONICAL = Set.of(
            new Site(BLOCK_COUNTS, "configured"),
            new Site(BLOCK_COUNTS, "isRemainder"),
            new Site(BLOCK_COUNTS, "resolve"),
            new Site(LITERATURE, "isRest"),
            new Site(LITERATURE, "isHeld"),
            new Site(LITERATURE, "count"),
            new Site(LITERATURE, "moved"),
            new Site(LITERATURE, "skip"),
            new Site("vn/unicom/thi360/exam/application/ExamVersionSnapshot.java", "legacyCounts"));

    /** A task may hold a transitional (a) entry only for a file it owns (plan B2, B5). */
    private static final Map<String, Set<String>> UNTIL_FILES = Map.of("T7", Set.of(
            "vn/unicom/thi360/exam/application/SolverInputBuilder.java",
            "vn/unicom/thi360/exam/application/MapidRuleCompiler.java"));

    @Test
    void everyReaderOfTheExamModuleIsListed() throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(SOURCES.resolve(SCANNED))) {
            files = walk.filter(path -> path.toString().endsWith(".java")).sorted().toList();
        }
        List<JavaFileObject> units = new ArrayList<>();
        for (Path file : files) {
            units.add(new Source(SOURCES.relativize(file).toString().replace('\\', '/'), Files.readString(file)));
        }
        Set<Site> reads = scan(units);
        List<String> violations = check(reads, allowlist(ALLOWLIST));

        assertThat(reads).as("the scanner sees the canonical readers").contains(
                new Site(BLOCK_COUNTS, "configured"), new Site(BLOCK_COUNTS, "resolve"));
        assertThat(violations).isEmpty();
    }

    @Test
    void untilEntriesOnlyForT7Files() throws IOException {
        for (Entry entry : allowlist(ALLOWLIST)) {
            if (entry.until() != null) {
                assertThat(entry.kind()).as(entry.toString()).isEqualTo("a");
                assertThat(UNTIL_FILES.getOrDefault(entry.until(), Set.of())).as(entry.toString()).contains(entry.file());
            }
        }
    }

    @Test
    void canariesShowWhatTheScannerCatches() throws IOException {
        List<JavaFileObject> units = List.of(
                canary("Reads.java", "vn/unicom/thi360/exam/application/CanaryReads.java"),
                canary("BlockCounts.java", BLOCK_COUNTS));
        Set<Site> reads = scan(units);
        List<String> violations = check(reads, allowlist(CANARY + "allowlist.json"));

        String reads0 = "vn/unicom/thi360/exam/application/CanaryReads.java";
        assertThat(reads).containsExactlyInAnyOrder(
                new Site(reads0, "literalRead"),
                new Site(reads0, "wrapperCall"),
                new Site(reads0, "selfDeclaredCanonical"),
                new Site(reads0, "resultWithoutUntil"),
                new Site(reads0, "listedConfiguration"),
                new Site(BLOCK_COUNTS, "configured"),
                new Site(BLOCK_COUNTS, "extra"));
        assertThat(violations).containsExactlyInAnyOrder(
                "unlisted " + reads0 + "#literalRead",
                "unlisted " + reads0 + "#wrapperCall",
                "not canonical (p) " + reads0 + "#selfDeclaredCanonical",
                "result (a) without until " + reads0 + "#resultWithoutUntil",
                "not canonical (p) " + BLOCK_COUNTS + "#extra");
    }

    private static JavaFileObject canary(String resource, String path) throws IOException {
        try (InputStream in = BlockCountReadersTest.class.getResourceAsStream(CANARY + resource + ".txt")) {
            return new Source(path, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    static List<String> check(Set<Site> reads, List<Entry> entries) {
        Map<Site, Entry> listed = new LinkedHashMap<>();
        List<String> violations = new ArrayList<>();
        for (Entry entry : entries) {
            Site site = new Site(entry.file(), entry.method());
            if (listed.put(site, entry) != null) violations.add("duplicate " + site);
            if (!Set.of("a", "b", "c", "p").contains(entry.kind()) || entry.owner() == null || entry.owner().isBlank()) {
                violations.add("malformed " + site);
            }
        }
        for (Site site : reads) {
            Entry entry = listed.get(site);
            if (entry == null) {
                violations.add("unlisted " + site);
            } else if ("p".equals(entry.kind()) && !CANONICAL.contains(site)) {
                violations.add("not canonical (p) " + site);
            } else if ("a".equals(entry.kind()) && entry.until() == null) {
                violations.add("result (a) without until " + site);
            }
        }
        for (Site site : listed.keySet()) {
            if (!reads.contains(site)) violations.add("stale " + site);
        }
        return violations;
    }

    static Set<Site> scan(List<JavaFileObject> units) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager files = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            JavacTask task = (JavacTask) compiler.getTask(null, files, diagnostics,
                    List.of("-proc:none", "-implicit:none", "-classpath", System.getProperty("java.class.path")),
                    null, units);
            Iterable<? extends CompilationUnitTree> trees = task.parse();
            task.analyze();
            List<String> errors = diagnostics.getDiagnostics().stream()
                    .filter(d -> d.getKind() == Diagnostic.Kind.ERROR).map(d -> d.getSource() + ": " + d).toList();
            assertThat(errors).as("sources attribute without errors").isEmpty();
            Trees treeUtils = Trees.instance(task);
            Set<Site> reads = new TreeSet<>(Comparator.comparing(Site::file).thenComparing(Site::method));
            for (CompilationUnitTree unit : trees) {
                String file = unit.getSourceFile().toUri().getPath().substring(1);
                new Reader(treeUtils, file, reads).scan(unit, null);
            }
            return reads;
        }
    }

    private static final class Reader extends TreePathScanner<Void, Void> {
        private final Trees trees;
        private final String file;
        private final Set<Site> reads;

        Reader(Trees trees, String file, Set<Site> reads) {
            this.trees = trees;
            this.file = file;
            this.reads = reads;
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
            if (node.getArguments().isEmpty() && node.getMethodSelect() instanceof MemberSelectTree select
                    && FIELDS.contains(select.getIdentifier().toString())
                    && isBlockGetter(trees.getElement(new TreePath(getCurrentPath(), select)))) {
                record();
            }
            return super.visitMethodInvocation(node, unused);
        }

        @Override
        public Void visitMemberReference(MemberReferenceTree node, Void unused) {
            if (FIELDS.contains(node.getName().toString()) && isBlockGetter(trees.getElement(getCurrentPath()))) {
                record();
            }
            return super.visitMemberReference(node, unused);
        }

        @Override
        public Void visitLiteral(LiteralTree node, Void unused) {
            if (node.getValue() instanceof String value && FIELDS.contains(value) && !isWrittenKey(node)) record();
            return super.visitLiteral(node, unused);
        }

        private boolean isWrittenKey(LiteralTree node) {
            Tree parent = getCurrentPath().getParentPath().getLeaf();
            return parent instanceof MethodInvocationTree call && !call.getArguments().isEmpty()
                    && call.getArguments().getFirst() == node
                    && call.getMethodSelect() instanceof MemberSelectTree select
                    && WRITES.contains(select.getIdentifier().toString());
        }

        private static boolean isBlockGetter(Element element) {
            return element instanceof ExecutableElement method && method.getParameters().isEmpty()
                    && method.getEnclosingElement() instanceof TypeElement owner
                    && owner.getQualifiedName().contentEquals(BLOCK);
        }

        private void record() {
            reads.add(new Site(file, enclosingMember()));
        }

        private String enclosingMember() {
            for (TreePath path = getCurrentPath(); path != null; path = path.getParentPath()) {
                Tree leaf = path.getLeaf();
                if (leaf instanceof MethodTree method) return method.getName().toString();
                if (leaf instanceof VariableTree variable) {
                    Element element = trees.getElement(path);
                    if (element != null && element.getKind() == ElementKind.FIELD) return variable.getName().toString();
                }
            }
            return "<class>";
        }
    }

    private static List<Entry> allowlist(String resource) throws IOException {
        try (InputStream in = BlockCountReadersTest.class.getResourceAsStream(resource)) {
            return List.of(new ObjectMapper().readValue(in, Entry[].class));
        }
    }

    /** One allowlist entry: {@code kind} is a, b, c or p (plan B5); {@code until} only on (a). */
    record Entry(String file, String method, String kind, String owner, String until, String reason) { }

    record Site(String file, String method) {
        @Override
        public String toString() {
            return file + "#" + method;
        }
    }

    private static final class Source extends SimpleJavaFileObject {
        private final String content;

        Source(String path, String content) {
            super(URI.create("string:///" + path), Kind.SOURCE);
            this.content = content;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return content;
        }
    }
}
