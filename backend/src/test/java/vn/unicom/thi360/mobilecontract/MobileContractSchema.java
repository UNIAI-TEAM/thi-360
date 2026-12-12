package vn.unicom.thi360.mobilecontract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public final class MobileContractSchema {

    private static final String LOCAL_SCHEMA_REF_PREFIX = "#/components/schemas/";
    private static final Set<String> HTTP_METHODS = Set.of(
            "get", "put", "post", "delete", "options", "head", "patch", "trace");

    private static final Set<String> SUPPORTED_KEYWORDS = Set.of(
            "type",
            "$ref",
            "properties",
            "required",
            "additionalProperties",
            "items",
            "enum",
            "allOf",
            "anyOf",
            "oneOf",
            "discriminator",
            "format",
            "minLength",
            "maxLength",
            "minItems",
            "maxItems",
            "minimum",
            "maximum");

    private static final Set<String> IGNORED_ANNOTATION_KEYWORDS = Set.of(
            "description",
            "example",
            "examples",
            "default",
            "title",
            "deprecated",
            "readOnly",
            "writeOnly");

    private static final Set<String> VALIDATED_FORMATS = Set.of(
            "date-time", "date", "uuid", "int32", "int64", "double", "float");

    // Formats not structurally verifiable on JSON strings; intentionally skipped so unknown formats still fail fast.
    private static final Set<String> IGNORED_FORMATS = Set.of("binary", "password");

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private static final BigInteger INT32_MIN = BigInteger.valueOf(Integer.MIN_VALUE);
    private static final BigInteger INT32_MAX = BigInteger.valueOf(Integer.MAX_VALUE);
    private static final BigInteger INT64_MIN = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger INT64_MAX = BigInteger.valueOf(Long.MAX_VALUE);

    public record Violation(String path, String message) {
        @Override
        public String toString() {
            return path + ": " + message;
        }
    }

    private final JsonNode openApiRoot;
    private final JsonNode componentSchemas;

    public MobileContractSchema(JsonNode openApiRoot) {
        if (openApiRoot == null || !openApiRoot.isObject()) {
            throw new IllegalArgumentException("OpenAPI root must be a JSON object");
        }
        this.openApiRoot = openApiRoot;
        this.componentSchemas = openApiRoot.path("components").path("schemas");
    }

    public static MobileContractSchema load(Path openApiPath, ObjectMapper mapper) throws IOException {
        JsonNode root = mapper.readTree(Files.readString(openApiPath, StandardCharsets.UTF_8));
        return new MobileContractSchema(root);
    }

    public List<Violation> validateResponse(String operationId, int statusCode, JsonNode payload) {
        JsonNode responseSchema = resolveResponseSchema(operationId, statusCode);
        List<Violation> violations = new ArrayList<>();
        Set<JsonNode> dispatched = Collections.newSetFromMap(new IdentityHashMap<>());
        validateNode(responseSchema, payload, "$", dispatched, violations);
        return List.copyOf(violations);
    }

    private JsonNode resolveResponseSchema(String operationId, int statusCode) {
        JsonNode paths = openApiRoot.path("paths");
        if (!paths.isObject()) {
            throw new IllegalArgumentException("OpenAPI paths object missing");
        }
        for (Map.Entry<String, JsonNode> pathEntry : paths.properties()) {
            JsonNode pathItem = pathEntry.getValue();
            if (!pathItem.isObject()) {
                continue;
            }
            for (Map.Entry<String, JsonNode> opEntry : pathItem.properties()) {
                if (!HTTP_METHODS.contains(opEntry.getKey())) {
                    continue;
                }
                JsonNode op = opEntry.getValue();
                if (!operationId.equals(op.path("operationId").asText())) {
                    continue;
                }
                JsonNode response = op.path("responses").get(String.valueOf(statusCode));
                if (response == null || !response.isObject()) {
                    throw new IllegalArgumentException(
                            "Operation '" + operationId + "' has no response for status " + statusCode);
                }
                JsonNode content = response.path("content");
                JsonNode media = content.get("application/json");
                if (media == null || !media.isObject()) {
                    media = content.get("*/*");
                }
                if (media == null || !media.isObject() || !media.has("schema")) {
                    throw new IllegalArgumentException(
                            "Operation '" + operationId + "' status " + statusCode + " has no JSON schema");
                }
                return media.get("schema");
            }
        }
        throw new IllegalArgumentException("Unknown operationId: " + operationId);
    }

    private void validateNode(
            JsonNode schema,
            JsonNode value,
            String path,
            Set<JsonNode> dispatchedDiscriminators,
            List<Violation> violations) {
        if (schema.isBoolean()) {
            if (!schema.asBoolean()) {
                violations.add(new Violation(path, "value disallowed by false schema"));
            }
            return;
        }
        if (!schema.isObject()) {
            throw new IllegalArgumentException("Schema at " + path + " must be object or boolean");
        }

        assertSupportedKeywords(schema, path);

        if (schema.has("$ref")) {
            JsonNode target = resolveRef(schema.get("$ref").asText());
            validateNode(target, value, path, dispatchedDiscriminators, violations);
        }

        if (schema.has("type")) {
            checkType(schema.get("type"), value, path, violations);
        }

        if (schema.has("enum")) {
            checkEnum(schema.get("enum"), value, path, violations);
        }

        if (schema.has("format")) {
            checkFormat(schema.get("format").asText(), value, path, violations);
        }

        if (value.isTextual()) {
            checkStringConstraints(schema, value.asText(), path, violations);
        } else if (value.isNumber()) {
            checkNumberConstraints(schema, value.decimalValue(), path, violations);
        } else if (value.isArray()) {
            checkArrayConstraints(schema, value, path, violations);
        } else if (value.isObject()) {
            checkObjectConstraints(schema, value, path, dispatchedDiscriminators, violations);
        }

        if (schema.has("allOf")) {
            for (JsonNode branch : requireArray(schema, "allOf", path)) {
                validateNode(branch, value, path, dispatchedDiscriminators, violations);
            }
        }

        if (schema.has("anyOf")) {
            checkAnyOf(requireArray(schema, "anyOf", path), value, path, dispatchedDiscriminators, violations);
        }

        if (schema.has("oneOf")) {
            checkOneOf(requireArray(schema, "oneOf", path), value, path, dispatchedDiscriminators, violations);
        }
    }

    private void assertSupportedKeywords(JsonNode schema, String path) {
        Iterator<String> names = schema.fieldNames();
        while (names.hasNext()) {
            String key = names.next();
            if (!SUPPORTED_KEYWORDS.contains(key) && !IGNORED_ANNOTATION_KEYWORDS.contains(key)) {
                throw new IllegalArgumentException(
                        "Unsupported JSON Schema keyword '" + key + "' at " + path);
            }
        }
    }

    private JsonNode resolveRef(String ref) {
        if (!ref.startsWith(LOCAL_SCHEMA_REF_PREFIX)) {
            throw new IllegalArgumentException("Unsupported non-local $ref: " + ref);
        }
        String name = ref.substring(LOCAL_SCHEMA_REF_PREFIX.length());
        JsonNode target = componentSchemas.get(name);
        if (target == null) {
            throw new IllegalArgumentException("Unresolved $ref: " + ref);
        }
        return target;
    }

    private void checkType(JsonNode typeNode, JsonNode value, String path, List<Violation> violations) {
        List<String> allowed = new ArrayList<>();
        if (typeNode.isTextual()) {
            allowed.add(typeNode.asText());
        } else if (typeNode.isArray()) {
            for (JsonNode item : typeNode) {
                if (!item.isTextual()) {
                    throw new IllegalArgumentException("Invalid type entry in schema at " + path + ": " + item);
                }
                allowed.add(item.asText());
            }
        } else {
            throw new IllegalArgumentException("Invalid type keyword at " + path + ": " + typeNode);
        }
        for (String t : allowed) {
            if (matchesType(value, t)) {
                return;
            }
        }
        violations.add(new Violation(
                path, "expected " + String.join(" or ", allowed) + " but was " + describeType(value)));
    }

    private static boolean matchesType(JsonNode value, String schemaType) {
        return switch (schemaType) {
            case "object" -> value.isObject();
            case "array" -> value.isArray();
            case "string" -> value.isTextual();
            case "integer" -> value.isIntegralNumber();
            case "number" -> value.isNumber();
            case "boolean" -> value.isBoolean();
            case "null" -> value.isNull();
            default -> throw new IllegalArgumentException("Unsupported JSON Schema type: " + schemaType);
        };
    }

    private static String describeType(JsonNode value) {
        if (value.isNull()) {
            return "null";
        }
        if (value.isObject()) {
            return "object";
        }
        if (value.isArray()) {
            return "array";
        }
        if (value.isTextual()) {
            return "string";
        }
        if (value.isIntegralNumber()) {
            return "integer";
        }
        if (value.isNumber()) {
            return "number";
        }
        if (value.isBoolean()) {
            return "boolean";
        }
        return value.getNodeType().name().toLowerCase();
    }

    private static void checkEnum(JsonNode enumNode, JsonNode value, String path, List<Violation> violations) {
        if (!enumNode.isArray()) {
            throw new IllegalArgumentException("enum must be an array at " + path);
        }
        for (JsonNode allowed : enumNode) {
            if (allowed.equals(value)) {
                return;
            }
        }
        violations.add(new Violation(path, "value " + value + " not in enum " + enumNode));
    }

    private static void checkFormat(String format, JsonNode value, String path, List<Violation> violations) {
        if (IGNORED_FORMATS.contains(format)) {
            return;
        }
        if (!VALIDATED_FORMATS.contains(format)) {
            throw new IllegalArgumentException("Unsupported JSON Schema format '" + format + "' at " + path);
        }
        if (value.isNull()) {
            return;
        }
        switch (format) {
            case "date-time" -> {
                if (value.isTextual()) {
                    try {
                        OffsetDateTime.parse(value.asText());
                    } catch (DateTimeParseException ex) {
                        violations.add(new Violation(path, "invalid date-time '" + value.asText() + "'"));
                    }
                }
            }
            case "date" -> {
                if (value.isTextual()) {
                    try {
                        LocalDate.parse(value.asText());
                    } catch (DateTimeParseException ex) {
                        violations.add(new Violation(path, "invalid date '" + value.asText() + "'"));
                    }
                }
            }
            case "uuid" -> {
                if (value.isTextual()) {
                    String s = value.asText();
                    if (!UUID_PATTERN.matcher(s).matches()) {
                        violations.add(new Violation(path, "invalid uuid '" + s + "'"));
                    } else {
                        try {
                            UUID.fromString(s);
                        } catch (IllegalArgumentException ex) {
                            violations.add(new Violation(path, "invalid uuid '" + s + "'"));
                        }
                    }
                }
            }
            case "int32" -> {
                if (value.isIntegralNumber()) {
                    BigInteger n = value.bigIntegerValue();
                    if (n.compareTo(INT32_MIN) < 0 || n.compareTo(INT32_MAX) > 0) {
                        violations.add(new Violation(path, "integer out of int32 range: " + n));
                    }
                }
            }
            case "int64" -> {
                if (value.isIntegralNumber()) {
                    BigInteger n = value.bigIntegerValue();
                    if (n.compareTo(INT64_MIN) < 0 || n.compareTo(INT64_MAX) > 0) {
                        violations.add(new Violation(path, "integer out of int64 range: " + n));
                    }
                }
            }
            case "float" -> {
                if (value.isNumber() && !Float.isFinite(value.floatValue())) {
                    violations.add(new Violation(path, "number out of float range: " + value));
                }
            }
            case "double" -> {
                if (value.isNumber() && !Double.isFinite(value.doubleValue())) {
                    violations.add(new Violation(path, "number out of double range: " + value));
                }
            }
            default -> throw new IllegalStateException("Unexpected format: " + format);
        }
    }

    private static void checkStringConstraints(
            JsonNode schema, String text, String path, List<Violation> violations) {
        int len = text.codePointCount(0, text.length());
        if (schema.has("minLength")) {
            int min = schema.get("minLength").asInt();
            if (len < min) {
                violations.add(new Violation(path, "string length " + len + " < minLength " + min));
            }
        }
        if (schema.has("maxLength")) {
            int max = schema.get("maxLength").asInt();
            if (len > max) {
                violations.add(new Violation(path, "string length " + len + " > maxLength " + max));
            }
        }
    }

    private static void checkNumberConstraints(
            JsonNode schema, BigDecimal number, String path, List<Violation> violations) {
        if (schema.has("minimum")) {
            BigDecimal min = schema.get("minimum").decimalValue();
            if (number.compareTo(min) < 0) {
                violations.add(new Violation(path, "value " + number + " < minimum " + min));
            }
        }
        if (schema.has("maximum")) {
            BigDecimal max = schema.get("maximum").decimalValue();
            if (number.compareTo(max) > 0) {
                violations.add(new Violation(path, "value " + number + " > maximum " + max));
            }
        }
    }

    private void checkArrayConstraints(JsonNode schema, JsonNode array, String path, List<Violation> violations) {
        int size = array.size();
        if (schema.has("minItems")) {
            int min = schema.get("minItems").asInt();
            if (size < min) {
                violations.add(new Violation(path, "array size " + size + " < minItems " + min));
            }
        }
        if (schema.has("maxItems")) {
            int max = schema.get("maxItems").asInt();
            if (size > max) {
                violations.add(new Violation(path, "array size " + size + " > maxItems " + max));
            }
        }
        if (schema.has("items")) {
            JsonNode itemSchema = schema.get("items");
            for (int i = 0; i < size; i++) {
                validateNode(itemSchema, array.get(i), path + "[" + i + "]", freshDispatchedSet(), violations);
            }
        }
    }

    private void checkObjectConstraints(
            JsonNode schema,
            JsonNode obj,
            String path,
            Set<JsonNode> dispatchedDiscriminators,
            List<Violation> violations) {
        List<String> required = new ArrayList<>();
        if (schema.has("required")) {
            for (JsonNode reqItem : requireArray(schema, "required", path)) {
                String reqKey = reqItem.asText();
                required.add(reqKey);
                if (!obj.has(reqKey)) {
                    violations.add(new Violation(path + "." + reqKey, "missing required property '" + reqKey + "'"));
                }
            }
        }

        JsonNode props = schema.get("properties");
        if (props != null) {
            if (!props.isObject()) {
                throw new IllegalArgumentException("properties must be an object at " + path);
            }
            for (Map.Entry<String, JsonNode> propEntry : props.properties()) {
                String propName = propEntry.getKey();
                JsonNode propSchema = propEntry.getValue();
                if (!obj.has(propName)) {
                    if (propSchema.isObject()) {
                        assertSupportedKeywords(propSchema, path + "." + propName);
                    }
                    continue;
                }
                JsonNode propVal = obj.get(propName);
                // Springdoc OAS 3.1 omits nullable types on non-required Java fields that Jackson serializes as null.
                if (propVal.isNull() && !required.contains(propName)) {
                    if (propSchema.isObject()) {
                        assertSupportedKeywords(propSchema, path + "." + propName);
                    }
                    continue;
                }
                validateNode(
                        propSchema,
                        propVal,
                        path + "." + propName,
                        freshDispatchedSet(),
                        violations);
            }
        }

        if (schema.has("additionalProperties")) {
            JsonNode addSchema = schema.get("additionalProperties");
            for (Map.Entry<String, JsonNode> entry : obj.properties()) {
                String key = entry.getKey();
                if (props != null && props.has(key)) {
                    continue;
                }
                if (addSchema.isBoolean()) {
                    if (!addSchema.asBoolean()) {
                        violations.add(new Violation(
                                path + "." + key, "additional property '" + key + "' is not allowed"));
                    }
                } else {
                    validateNode(
                            addSchema,
                            entry.getValue(),
                            path + "." + key,
                            freshDispatchedSet(),
                            violations);
                }
            }
        }

        if (schema.has("discriminator") && !dispatchedDiscriminators.contains(schema)) {
            checkDiscriminator(schema, obj, path, dispatchedDiscriminators, violations);
        }
    }

    private void checkDiscriminator(
            JsonNode schema,
            JsonNode obj,
            String path,
            Set<JsonNode> dispatchedDiscriminators,
            List<Violation> violations) {
        JsonNode disc = schema.get("discriminator");
        String propName = disc.path("propertyName").asText("");
        if (propName.isEmpty()) {
            throw new IllegalArgumentException("discriminator.propertyName missing at " + path);
        }
        JsonNode discVal = obj.get(propName);
        if (discVal == null || discVal.isNull()) {
            boolean alreadyRequired = false;
            if (schema.has("required")) {
                for (JsonNode req : schema.get("required")) {
                    if (propName.equals(req.asText())) {
                        alreadyRequired = true;
                        break;
                    }
                }
            }
            if (!alreadyRequired) {
                violations.add(new Violation(path, "missing discriminator property '" + propName + "'"));
            }
            return;
        }
        if (!discVal.isTextual()) {
            violations.add(new Violation(
                    path + "." + propName,
                    "expected string for discriminator property '" + propName + "' but was " + describeType(discVal)));
            return;
        }
        String key = discVal.asText();
        JsonNode mapping = disc.get("mapping");
        String targetRef;
        if (mapping != null && mapping.isObject()) {
            JsonNode mapped = mapping.get(key);
            if (mapped == null || !mapped.isTextual()) {
                violations.add(new Violation(
                        path + "." + propName,
                        "value \"" + key + "\" not in discriminator mapping " + mappingKeys(mapping)));
                return;
            }
            targetRef = mapped.asText();
        } else {
            targetRef = LOCAL_SCHEMA_REF_PREFIX + key;
            if (!componentSchemas.has(key)) {
                violations.add(new Violation(
                        path + "." + propName,
                        "discriminator target schema '" + key + "' does not exist"));
                return;
            }
        }

        Set<JsonNode> nextDispatched = freshDispatchedSet();
        nextDispatched.addAll(dispatchedDiscriminators);
        nextDispatched.add(schema);
        validateNode(resolveRef(targetRef), obj, path, nextDispatched, violations);
    }

    private void checkAnyOf(
            JsonNode branches,
            JsonNode value,
            String path,
            Set<JsonNode> dispatchedDiscriminators,
            List<Violation> violations) {
        for (JsonNode branch : branches) {
            List<Violation> branchViolations = new ArrayList<>();
            validateNode(branch, value, path, dispatchedDiscriminators, branchViolations);
            if (branchViolations.isEmpty()) {
                return;
            }
        }
        violations.add(new Violation(path, "value did not match any branch of anyOf"));
    }

    private void checkOneOf(
            JsonNode branches,
            JsonNode value,
            String path,
            Set<JsonNode> dispatchedDiscriminators,
            List<Violation> violations) {
        int matches = 0;
        for (JsonNode branch : branches) {
            List<Violation> branchViolations = new ArrayList<>();
            validateNode(branch, value, path, dispatchedDiscriminators, branchViolations);
            if (branchViolations.isEmpty()) {
                matches++;
            }
        }
        if (matches != 1) {
            violations.add(new Violation(
                    path, "expected exactly 1 matching branch in oneOf but matched " + matches));
        }
    }

    private static JsonNode requireArray(JsonNode schema, String keyword, String path) {
        JsonNode node = schema.get(keyword);
        if (node == null || !node.isArray()) {
            throw new IllegalArgumentException(keyword + " must be an array at " + path);
        }
        return node;
    }

    private static List<String> mappingKeys(JsonNode mapping) {
        List<String> keys = new ArrayList<>();
        mapping.fieldNames().forEachRemaining(keys::add);
        return keys;
    }

    private static Set<JsonNode> freshDispatchedSet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }
}
