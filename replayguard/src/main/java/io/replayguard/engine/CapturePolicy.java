package io.replayguard.engine;

import java.util.Set;
import java.util.HashSet;
import java.util.regex.Pattern;

final class CapturePolicy {
    private static final String SKU = "[A-Z0-9_-]{1,32}";
    private static final String ID = "[1-9][0-9]{0,17}";
    private static final Pattern READ = Pattern.compile(
            "/(?:products(?:/" + SKU + ")?|carts/" + ID + "|orders/" + ID + ")");
    private static final Pattern ITEM = Pattern.compile("/carts/" + ID + "/items/" + SKU);
    private static final Set<String> POSTS = Set.of("/carts", "/cart/price", "/orders");

    private static final Pattern EXTERNAL_PATH = Pattern.compile(
            "/[A-Za-z0-9_-]{1,64}(?:/[A-Za-z0-9_-]{1,64}){0,7}");
    private final Set<String> externalRoutes;

    // Blank keeps the original shop policy. Non-blank replaces it completely.
    CapturePolicy(String configuredRoutes) {
        if (configuredRoutes.isBlank()) {
            externalRoutes = Set.of();
            return;
        }
        var entries = configuredRoutes.split(",", -1);
        if (entries.length > 1000) throw new IllegalArgumentException("Too many read-only routes");
        Set<String> routes = new HashSet<>();
        for (String entry : entries) {
            String route = entry.trim();
            if (route.length() > 256 || !EXTERNAL_PATH.matcher(route).matches() || !routes.add(route)) {
                throw new IllegalArgumentException("Invalid or duplicate read-only route");
            }
        }
        externalRoutes = Set.copyOf(routes);
    }

    boolean allowed(String method, String path) {
        if (!externalRoutes.isEmpty()) {
            return "GET".equals(method) && externalRoutes.contains(path);
        }
        return switch (method) {
            case "GET" -> READ.matcher(path).matches();
            case "POST" -> POSTS.contains(path);
            case "PUT" -> ITEM.matcher(path).matches();
            default -> false;
        };
    }

    boolean safeToReplay(String method, String path) {
        return allowed(method, path) && ("GET".equals(method)
                || ("POST".equals(method) && "/cart/price".equals(path)));
    }
}
