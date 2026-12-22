package io.replayguard.engine;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.ArrayNode;

final class TrafficSanitizer {
    private static final String MASK = "[REDACTED]";
    private static final Set<String> DEFAULT_FIELDS = Set.of(
            "password", "passwd", "passphrase", "token", "accesstoken", "refreshtoken",
            "idtoken", "apikey", "authorization", "cookie", "setcookie", "secret",
            "clientsecret", "credential", "credentials", "privatekey", "sessionid",
            "sessiontoken", "authtoken", "bearertoken");
    private static final Pattern SAFE_KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,63}");
    private final Set<String> fields = new HashSet<>(DEFAULT_FIELDS);
    private final JsonMapper json;

    record Sanitized(String json, boolean redacted) {}
    record Query(String name, String value) {}

    TrafficSanitizer(JsonMapper json, String extraFields) {
        this.json = json;
        for (String field : extraFields.split(",")) {
            if (!field.isBlank()) fields.add(canonical(field));
        }
    }

    private static String canonical(String field) {
        return field.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private boolean sensitive(String name) {
        String key = canonical(name);
        return fields.contains(key) || key.endsWith("token") || key.endsWith("password")
                || key.endsWith("secret") || key.endsWith("apikey") || key.endsWith("credential");
    }

    Sanitized body(byte[] bytes) {
        if (bytes.length == 0) return new Sanitized(null, false);
        JsonNode tree = json.readTree(bytes);
        if (tree == null || tree.isMissingNode()) throw new IllegalArgumentException("Missing JSON");
        if (tree.isString()) return new Sanitized(json.writeValueAsString(MASK), true);
        boolean redacted = mask(tree);
        return new Sanitized(json.writeValueAsString(tree), redacted);
    }

    private boolean mask(JsonNode node) {
        boolean changed = false;
        if (node instanceof ObjectNode object) {
            List<String> names = new ArrayList<>();
            object.properties().forEach(entry -> names.add(entry.getKey()));
            for (String name : names) {
                if (sensitive(name)) {
                    object.put(name, MASK);
                    changed = true;
                } else {
                    changed |= mask(object.get(name));
                }
            }
        } else if (node instanceof ArrayNode array) {
            for (JsonNode child : array) changed |= mask(child);
        }
        return changed;
    }

    Sanitized query(String raw) {
        if (raw == null || raw.isEmpty()) return new Sanitized("[]", false);
        List<Query> entries = new ArrayList<>();
        boolean redacted = false;
        for (String part : raw.split("&", -1)) {
            String[] pair = part.split("=", 2);
            String name = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
            String value = URLDecoder.decode(pair.length == 2 ? pair[1] : "", StandardCharsets.UTF_8);
            // Only known synthetic numeric parameters retain their values.
            boolean keep = !sensitive(name) && Set.of("page", "limit", "offset").contains(name)
                    && value.matches("[0-9]{1,9}");
            boolean safeName = SAFE_KEY.matcher(name).matches();
            entries.add(new Query(safeName ? name : MASK, keep ? value : MASK));
            redacted |= !keep || !safeName;
        }
        return new Sanitized(json.writeValueAsString(entries), redacted);
    }

    String headers(String contentType, String accept) {
        // Store normalized media types only. Credential-bearing headers are never read for storage.
        Map<String, String> normalized = new java.util.LinkedHashMap<>();
        if (isJson(contentType)) normalized.put("content-type", "application/json");
        if ("application/json".equalsIgnoreCase(accept)) normalized.put("accept", "application/json");
        return json.writeValueAsString(normalized);
    }

    static boolean isJson(String value) {
        if (value == null) return false;
        String media = value.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        return media.equals("application/json") || media.matches("application/[a-z0-9.+-]+[+]json");
    }
}
