package vn.unicom.thi360.realtime;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import vn.unicom.thi360.realtime.spi.Topic;

public final class EmitCatalogScanner {

    public static final String PENDING_MARKER = "pending";
    public static final String NO_EMIT_MARKER = "không phát";

    public static final Map<String, Set<String>> MODULE_SOURCE_TABLES = Map.of(
            "attempt", Set.of(
                    "attempt.attempt",
                    "attempt.attempt_part",
                    "attempt.attempt_item",
                    "attempt.attempt_event",
                    "attempt.essay_grade",
                    "attempt.essay_ai_draft",
                    "attempt.essay_assignment",
                    "attempt.official_grade_item",
                    "attempt.official_grade_revision",
                    "attempt.score_correction",
                    "attempt.score_correction_target",
                    "attempt.score_publication",
                    "attempt.regrade_case",
                    "attempt.regrade_case_item",
                    "attempt.student_notification"),
            "ai", Set.of("ai.task", "ai.output"),
            "support", Set.of("support.*"),
            "commerce", Set.of("commerce.purchase_order", "commerce.payment", "commerce.refund"),
            "identity", Set.of("identity.import_batch"),
            "exam", Set.of("exam.exam_check_job"),
            "audit", Set.of("audit.audit_event"));

    private static final Map<String, String> BUILTIN_WRITE_FUNCTIONS = Map.of(
            "captureOfficialGrade", "attempt.official_grade_revision");

    private static final Pattern TABLE_ANN = Pattern.compile(
            "@Table\\s*+\\(([^)]*+)\\)", Pattern.DOTALL);
    private static final Pattern ANN_NAME = Pattern.compile("name\\s*+=\\s*+\"([^\"]++)\"");
    private static final Pattern ANN_SCHEMA = Pattern.compile("schema\\s*+=\\s*+\"([^\"]++)\"");
    private static final Pattern CLASS_DECL = Pattern.compile(
            "\\b(?:class|record|enum)\\s++([A-Z][A-Za-z0-9_]*+)\\b");
    private static final Pattern REPO_DECL = Pattern.compile(
            "\\binterface\\s++([A-Z][A-Za-z0-9_]*+)\\s++extends\\s++[^{;]*?(?:JpaRepository|CrudRepository|ListCrudRepository|Repository)\\s*+<\\s*+([A-Z][A-Za-z0-9_]*+)\\s*+,");
    private static final Pattern MODIFYING_METHOD = Pattern.compile(
            "@Modifying(?:\\s*+\\([^)]*+\\))?(?:\\s*+@\\w++(?:\\s*+\\([^)]*+\\))?)*+\\s++(?:[A-Za-z0-9_<>,?\\[\\].]++\\s++)+?([a-z][A-Za-z0-9_]*+)\\s*+\\(",
            Pattern.DOTALL);
    private static final Pattern SQL_INSERT = Pattern.compile(
            "(?i)\\bINSERT\\s++INTO\\s++(?:([a-z_][a-z0-9_]*+)\\.)?([a-z_][a-z0-9_]*+)");
    private static final Pattern SQL_UPDATE = Pattern.compile(
            "(?i)\\bUPDATE\\s++(?:ONLY\\s++)?(?:([a-z_][a-z0-9_]*+)\\.)?([a-z_][a-z0-9_]*+)");
    private static final Pattern SQL_DELETE = Pattern.compile(
            "(?i)\\bDELETE\\s++FROM\\s++(?:ONLY\\s++)?(?:([a-z_][a-z0-9_]*+)\\.)?([a-z_][a-z0-9_]*+)");
    private static final Pattern METHOD_NAME_OPEN = Pattern.compile(
            "\\b([a-z_][A-Za-z0-9_]*+)\\s*+\\(");
    private static final Pattern THROWS_CLAUSE = Pattern.compile(
            "\\s*+(?:throws\\s++[A-Za-z0-9_.]++(?:\\s*+,\\s*+[A-Za-z0-9_.]++)*+\\s*+)?\\{");
    private static final Pattern REPO_VAR = Pattern.compile(
            "\\b([A-Z][A-Za-z0-9_]*+)\\s++([a-z_][A-Za-z0-9_]*+)\\s*+[;=,)]");
    private static final Pattern METHOD_CALL = Pattern.compile(
            "\\b([a-z_][A-Za-z0-9_]*+)\\s*+\\.\\s*+([a-z_][A-Za-z0-9_]*+)\\s*+\\(");
    private static final Set<String> CONTROL_KEYWORDS = Set.of(
            "if", "for", "while", "switch", "catch", "try", "synchronized", "return", "new", "else");
    private static final Set<String> NON_RETURN_TYPE_KEYWORDS = Set.of(
            "abstract", "assert", "case", "catch", "class", "default", "do", "else", "enum",
            "extends", "final", "finally", "for", "if", "implements", "import", "interface",
            "native", "new", "package", "private", "protected", "public", "record", "return",
            "static", "strictfp", "switch", "synchronized", "throw", "throws", "try", "while",
            "yield");

    public record WriteSiteKey(String className, String methodName, String table, String kind)
            implements Comparable<WriteSiteKey> {
        @Override
        public int compareTo(WriteSiteKey other) {
            return Comparator.comparing(WriteSiteKey::className)
                    .thenComparing(WriteSiteKey::methodName)
                    .thenComparing(WriteSiteKey::table)
                    .thenComparing(WriteSiteKey::kind)
                    .compare(this, other);
        }

        public String format() {
            return className + "." + methodName + " (" + table + ", " + kind + ")";
        }
    }

    public record ScanReport(List<String> missing, List<String> stale, List<String> errors, boolean pendingSkipped) {
        public static ScanReport empty() {
            return new ScanReport(List.of(), List.of(), List.of(), false);
        }

        public static ScanReport skipped() {
            return new ScanReport(List.of(), List.of(), List.of(), true);
        }
    }

    public ScanReport scanModule(
            String moduleName,
            Path sourceRoot,
            Set<String> sourceTables,
            List<String> catalogLines) throws IOException {
        return scanFiles(moduleName, collectJavaFiles(sourceRoot), sourceTables, catalogLines, Map.of());
    }

    public ScanReport scanFiles(
            String moduleName,
            List<Path> javaFiles,
            Set<String> sourceTables,
            List<String> catalogLines,
            Map<String, String> extraWriteFunctions) throws IOException {
        for (String line : catalogLines) {
            if (PENDING_MARKER.equals(line.trim())) {
                return ScanReport.skipped();
            }
        }

        List<String> errors = new ArrayList<>();
        Map<WriteSiteKey, Integer> expected = new TreeMap<>();
        Map<String, String> writeFunctions = new HashMap<>(BUILTIN_WRITE_FUNCTIONS);
        if (extraWriteFunctions != null) {
            writeFunctions.putAll(extraWriteFunctions);
        }

        for (String rawLine : catalogLines) {
            String trimmed = rawLine.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String[] cols = rawLine.split("\t", -1);
            if (cols.length < 7) {
                errors.add("Invalid TSV row (expected 7 columns): " + rawLine);
                continue;
            }
            String cls = cols[0].trim();
            String method = cols[1].trim();
            String table = cols[2].trim().toLowerCase(Locale.ROOT);
            String kind = cols[3].trim().toUpperCase(Locale.ROOT);
            int count;
            try {
                count = Integer.parseInt(cols[4].trim());
            } catch (NumberFormatException ex) {
                errors.add("Invalid count in TSV row: " + rawLine);
                continue;
            }
            String outcome = cols[5].trim();
            String reason = cols[6].trim();
            validateOutcome(outcome, reason, rawLine, errors);
            if ("IMPLICIT".equals(kind)) {
                continue;
            }
            WriteSiteKey key = new WriteSiteKey(cls, method, table, kind);
            expected.merge(key, count, Integer::sum);
        }

        List<SourceFile> parsedFiles = new ArrayList<>();
        for (Path file : javaFiles) {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            String clean = stripCommentsPreserveStrings(raw);
            parsedFiles.add(new SourceFile(file, clean, blankStringLiterals(clean)));
        }

        Map<String, String> entityToTable = discoverEntities(moduleName, parsedFiles);
        Map<String, RepoMeta> repoMetas = discoverRepositories(parsedFiles, entityToTable, sourceTables);

        Map<WriteSiteKey, Integer> actual = new TreeMap<>();
        for (SourceFile sf : parsedFiles) {
            if (repoMetas.containsKey(sf.simpleName())) {
                continue;
            }
            scanSingleSource(moduleName, sf, sourceTables, repoMetas, writeFunctions, actual);
        }

        List<String> missing = new ArrayList<>();
        List<String> stale = new ArrayList<>();
        Set<WriteSiteKey> allKeys = new HashSet<>();
        allKeys.addAll(actual.keySet());
        allKeys.addAll(expected.keySet());
        List<WriteSiteKey> sortedKeys = new ArrayList<>(allKeys);
        sortedKeys.sort(Comparator.naturalOrder());

        for (WriteSiteKey key : sortedKeys) {
            int act = actual.getOrDefault(key, 0);
            int exp = expected.getOrDefault(key, 0);
            if (act > exp) {
                missing.add(key.format() + ": actual=" + act + ", catalog=" + exp);
            } else if (exp > act) {
                stale.add(key.format() + ": actual=" + act + ", catalog=" + exp);
            }
        }

        return new ScanReport(List.copyOf(missing), List.copyOf(stale), List.copyOf(errors), false);
    }

    private static List<Path> collectJavaFiles(Path root) throws IOException {
        if (Files.isRegularFile(root)) {
            return List.of(root);
        }
        if (!Files.exists(root)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.walk(root)) {
            return stream.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                    .sorted()
                    .toList();
        }
    }

    private static Map<String, String> discoverEntities(String defaultSchema, List<SourceFile> files) {
        Map<String, String> result = new HashMap<>();
        for (SourceFile sf : files) {
            Matcher tableMatcher = TABLE_ANN.matcher(sf.clean());
            if (!tableMatcher.find()) {
                continue;
            }
            String attrs = tableMatcher.group(1);
            Matcher nameMatcher = ANN_NAME.matcher(attrs);
            if (!nameMatcher.find()) {
                continue;
            }
            String tableName = nameMatcher.group(1).trim().toLowerCase(Locale.ROOT);
            Matcher schemaMatcher = ANN_SCHEMA.matcher(attrs);
            String schema = schemaMatcher.find()
                    ? schemaMatcher.group(1).trim().toLowerCase(Locale.ROOT)
                    : defaultSchema.toLowerCase(Locale.ROOT);
            Matcher classMatcher = CLASS_DECL.matcher(sf.clean());
            if (classMatcher.find()) {
                result.put(classMatcher.group(1), schema + "." + tableName);
            }
        }
        return result;
    }

    private static Map<String, RepoMeta> discoverRepositories(
            List<SourceFile> files,
            Map<String, String> entityToTable,
            Set<String> sourceTables) {
        Map<String, RepoMeta> result = new HashMap<>();
        for (SourceFile sf : files) {
            Matcher repoMatcher = REPO_DECL.matcher(sf.clean());
            if (!repoMatcher.find()) {
                continue;
            }
            String repoName = repoMatcher.group(1);
            String entityName = repoMatcher.group(2);
            String table = entityToTable.get(entityName);
            if (table == null || !matchesSourceTable(table, sourceTables)) {
                continue;
            }
            Set<String> modifying = new HashSet<>();
            Matcher modMatcher = MODIFYING_METHOD.matcher(sf.codeWithoutStrings());
            while (modMatcher.find()) {
                modifying.add(modMatcher.group(1));
            }
            result.put(repoName, new RepoMeta(table, Set.copyOf(modifying)));
        }
        return result;
    }

    private static void scanSingleSource(
            String moduleName,
            SourceFile sf,
            Set<String> sourceTables,
            Map<String, RepoMeta> repoMetas,
            Map<String, String> writeFunctions,
            Map<WriteSiteKey, Integer> actual) {
        String clean = sf.clean();
        String codeWithoutStrings = sf.codeWithoutStrings();
        String className = sf.simpleName();
        List<MethodSpan> methods = findMethodSpans(codeWithoutStrings);

        for (StringLiteral lit : extractStringLiterals(clean)) {
            String method = enclosingMethod(methods, lit.startOffset());
            scanSqlPattern(SQL_INSERT, "SQL_INSERT", moduleName, className, method, lit.content(), sourceTables, actual);
            scanSqlPattern(SQL_UPDATE, "SQL_UPDATE", moduleName, className, method, lit.content(), sourceTables, actual);
            scanSqlPattern(SQL_DELETE, "SQL_DELETE", moduleName, className, method, lit.content(), sourceTables, actual);
        }

        Map<String, RepoMeta> varsToRepo = new LinkedHashMap<>();
        Matcher varMatcher = REPO_VAR.matcher(codeWithoutStrings);
        while (varMatcher.find()) {
            String typeName = varMatcher.group(1);
            String varName = varMatcher.group(2);
            RepoMeta meta = repoMetas.get(typeName);
            if (meta != null) {
                varsToRepo.put(varName, meta);
            }
        }

        Matcher callMatcher = METHOD_CALL.matcher(codeWithoutStrings);
        while (callMatcher.find()) {
            String receiver = callMatcher.group(1);
            String calledMethod = callMatcher.group(2);
            int offset = callMatcher.start();
            String enclosing = enclosingMethod(methods, offset);

            String fnTable = writeFunctions.get(calledMethod);
            if (fnTable != null && matchesSourceTable(fnTable, sourceTables)) {
                WriteSiteKey key = new WriteSiteKey(className, enclosing, fnTable, "FN_CALL");
                actual.merge(key, 1, Integer::sum);
                continue;
            }

            RepoMeta repo = varsToRepo.get(receiver);
            if (repo == null) {
                continue;
            }
            if (calledMethod.startsWith("save")) {
                actual.merge(new WriteSiteKey(className, enclosing, repo.table(), "JPA_SAVE"), 1, Integer::sum);
            } else if (calledMethod.startsWith("delete")) {
                actual.merge(new WriteSiteKey(className, enclosing, repo.table(), "JPA_DELETE"), 1, Integer::sum);
            } else if (repo.modifyingMethods().contains(calledMethod)) {
                actual.merge(new WriteSiteKey(className, enclosing, repo.table(), "JPA_MODIFYING"), 1, Integer::sum);
            }
        }
    }

    private static void scanSqlPattern(
            Pattern pattern,
            String kind,
            String defaultSchema,
            String className,
            String methodName,
            String content,
            Set<String> sourceTables,
            Map<WriteSiteKey, Integer> actual) {
        Matcher m = pattern.matcher(content);
        while (m.find()) {
            String schema = m.group(1) != null ? m.group(1) : defaultSchema;
            String table = m.group(2);
            String qualified = (schema + "." + table).toLowerCase(Locale.ROOT);
            if (matchesSourceTable(qualified, sourceTables)) {
                actual.merge(new WriteSiteKey(className, methodName, qualified, kind), 1, Integer::sum);
            }
        }
    }

    private static boolean matchesSourceTable(String qualifiedTable, Set<String> sourceTables) {
        String lower = qualifiedTable.toLowerCase(Locale.ROOT);
        if (sourceTables.contains(lower)) {
            return true;
        }
        int dot = lower.indexOf('.');
        if (dot > 0) {
            String wildcard = lower.substring(0, dot) + ".*";
            return sourceTables.contains(wildcard);
        }
        return false;
    }

    private static void validateOutcome(String outcome, String reason, String rawLine, List<String> errors) {
        if (NO_EMIT_MARKER.equals(outcome)) {
            if (reason.isEmpty()) {
                errors.add("Missing reason for 'không phát' in TSV row: " + rawLine);
            }
            return;
        }
        if (outcome.isEmpty()) {
            errors.add("Unknown topic/outcome '" + outcome + "' in TSV row: " + rawLine);
            return;
        }
        String[] parts = outcome.split(",", -1);
        Set<Topic> seen = new HashSet<>();
        for (String rawPart : parts) {
            String part = rawPart.trim();
            Optional<Topic> topic = Topic.fromWireName(part);
            if (topic.isEmpty()) {
                errors.add("Unknown topic/outcome '" + outcome + "' in TSV row: " + rawLine);
                return;
            }
            if (!seen.add(topic.get())) {
                errors.add("Duplicate topic '" + topic.get().wireName() + "' in TSV row: " + rawLine);
                return;
            }
        }
    }

    private static List<MethodSpan> findMethodSpans(String code) {
        List<MethodSpan> spans = new ArrayList<>();
        Matcher m = METHOD_NAME_OPEN.matcher(code);
        while (m.find()) {
            String name = m.group(1);
            if (CONTROL_KEYWORDS.contains(name) || !hasReturnTypeBefore(code, m.start(1))) {
                continue;
            }
            int openParen = m.end() - 1;
            int closeParen = findMatchingParen(code, openParen);
            if (closeParen < 0) {
                continue;
            }
            Matcher throwsMatcher = THROWS_CLAUSE.matcher(code);
            throwsMatcher.region(closeParen + 1, code.length());
            if (!throwsMatcher.lookingAt()) {
                continue;
            }
            int openBrace = throwsMatcher.end() - 1;
            int closeBrace = findMatchingBrace(code, openBrace);
            if (closeBrace > openBrace) {
                spans.add(new MethodSpan(name, openBrace, closeBrace));
            }
        }
        return spans;
    }

    private static boolean hasReturnTypeBefore(String code, int nameStart) {
        if (nameStart <= 0 || !Character.isWhitespace(code.charAt(nameStart - 1))) {
            return false;
        }
        int end = nameStart - 1;
        while (end >= 0 && Character.isWhitespace(code.charAt(end))) {
            end--;
        }
        if (end < 0) {
            return false;
        }
        char prev = code.charAt(end);
        if (prev == '>' || prev == ']') {
            return true;
        }
        if (!Character.isJavaIdentifierPart(prev)) {
            return false;
        }
        int start = end;
        while (start > 0 && Character.isJavaIdentifierPart(code.charAt(start - 1))) {
            start--;
        }
        if (!Character.isJavaIdentifierStart(code.charAt(start))) {
            return false;
        }
        String token = code.substring(start, end + 1);
        return !NON_RETURN_TYPE_KEYWORDS.contains(token);
    }

    private static int findMatchingParen(String code, int openParen) {
        int depth = 0;
        for (int i = openParen; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            } else if (c == ';') {
                return -1;
            }
        }
        return -1;
    }

    private static String enclosingMethod(List<MethodSpan> methods, int offset) {
        MethodSpan best = null;
        for (MethodSpan span : methods) {
            if (offset >= span.start() && offset <= span.end()) {
                if (best == null || (span.end() - span.start()) < (best.end() - best.start())) {
                    best = span;
                }
            }
        }
        return best != null ? best.name() : "<class>";
    }

    private static int findMatchingBrace(String code, int openBrace) {
        int depth = 0;
        for (int i = openBrace; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String stripCommentsPreserveStrings(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int n = src.length();
        int i = 0;
        while (i < n) {
            char c = src.charAt(i);
            if (c == '"' && i + 2 < n && src.charAt(i + 1) == '"' && src.charAt(i + 2) == '"') {
                out.append("\"\"\"");
                i += 3;
                while (i < n) {
                    if (src.charAt(i) == '"' && i + 2 < n && src.charAt(i + 1) == '"' && src.charAt(i + 2) == '"') {
                        out.append("\"\"\"");
                        i += 3;
                        break;
                    }
                    if (src.charAt(i) == '\\' && i + 1 < n) {
                        out.append(src.charAt(i)).append(src.charAt(i + 1));
                        i += 2;
                    } else {
                        out.append(src.charAt(i));
                        i++;
                    }
                }
            } else if (c == '"') {
                out.append(c);
                i++;
                while (i < n) {
                    char sc = src.charAt(i);
                    out.append(sc);
                    i++;
                    if (sc == '\\' && i < n) {
                        out.append(src.charAt(i));
                        i++;
                    } else if (sc == '"') {
                        break;
                    }
                }
            } else if (c == '\'') {
                out.append(c);
                i++;
                while (i < n) {
                    char cc = src.charAt(i);
                    out.append(cc);
                    i++;
                    if (cc == '\\' && i < n) {
                        out.append(src.charAt(i));
                        i++;
                    } else if (cc == '\'') {
                        break;
                    }
                }
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                while (i < n && src.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                out.append("  ");
                i += 2;
                while (i < n) {
                    if (src.charAt(i) == '*' && i + 1 < n && src.charAt(i + 1) == '/') {
                        out.append("  ");
                        i += 2;
                        break;
                    }
                    out.append(src.charAt(i) == '\n' ? '\n' : ' ');
                    i++;
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static List<StringLiteral> extractStringLiterals(String clean) {
        List<StringLiteral> literals = new ArrayList<>();
        int n = clean.length();
        int i = 0;
        while (i < n) {
            char c = clean.charAt(i);
            if (c == '"' && i + 2 < n && clean.charAt(i + 1) == '"' && clean.charAt(i + 2) == '"') {
                int start = i;
                i += 3;
                StringBuilder buf = new StringBuilder();
                while (i < n) {
                    if (clean.charAt(i) == '"' && i + 2 < n
                            && clean.charAt(i + 1) == '"' && clean.charAt(i + 2) == '"') {
                        i += 3;
                        break;
                    }
                    buf.append(clean.charAt(i));
                    i++;
                }
                literals.add(new StringLiteral(start, buf.toString()));
            } else if (c == '"') {
                int start = i;
                i++;
                StringBuilder buf = new StringBuilder();
                while (i < n) {
                    char sc = clean.charAt(i);
                    i++;
                    if (sc == '\\' && i < n) {
                        buf.append(clean.charAt(i));
                        i++;
                    } else if (sc == '"') {
                        break;
                    } else {
                        buf.append(sc);
                    }
                }
                literals.add(new StringLiteral(start, buf.toString()));
            } else if (c == '\'') {
                i++;
                while (i < n) {
                    char cc = clean.charAt(i);
                    i++;
                    if (cc == '\\' && i < n) {
                        i++;
                    } else if (cc == '\'') {
                        break;
                    }
                }
            } else {
                i++;
            }
        }
        return literals;
    }

    private static String blankStringLiterals(String clean) {
        StringBuilder out = new StringBuilder(clean.length());
        int n = clean.length();
        int i = 0;
        while (i < n) {
            char c = clean.charAt(i);
            if (c == '"' && i + 2 < n && clean.charAt(i + 1) == '"' && clean.charAt(i + 2) == '"') {
                out.append("   ");
                i += 3;
                while (i < n) {
                    if (clean.charAt(i) == '"' && i + 2 < n
                            && clean.charAt(i + 1) == '"' && clean.charAt(i + 2) == '"') {
                        out.append("   ");
                        i += 3;
                        break;
                    }
                    out.append(clean.charAt(i) == '\n' ? '\n' : ' ');
                    i++;
                }
            } else if (c == '"') {
                out.append(' ');
                i++;
                while (i < n) {
                    char sc = clean.charAt(i);
                    out.append(sc == '\n' ? '\n' : ' ');
                    i++;
                    if (sc == '\\' && i < n) {
                        out.append(' ');
                        i++;
                    } else if (sc == '"') {
                        break;
                    }
                }
            } else if (c == '\'') {
                out.append(' ');
                i++;
                while (i < n) {
                    char cc = clean.charAt(i);
                    out.append(' ');
                    i++;
                    if (cc == '\\' && i < n) {
                        out.append(' ');
                        i++;
                    } else if (cc == '\'') {
                        break;
                    }
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private record SourceFile(Path path, String clean, String codeWithoutStrings) {
        String simpleName() {
            String fileName = path.getFileName().toString();
            return fileName.endsWith(".java") ? fileName.substring(0, fileName.length() - 5) : fileName;
        }
    }

    private record RepoMeta(String table, Set<String> modifyingMethods) {}

    private record MethodSpan(String name, int start, int end) {}

    private record StringLiteral(int startOffset, String content) {}
}
