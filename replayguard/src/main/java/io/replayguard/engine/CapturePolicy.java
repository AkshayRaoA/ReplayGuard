package io.replayguard.engine;

import java.util.Set;
import java.util.regex.Pattern;

final class CapturePolicy {
    private static final String SKU = "[A-Z0-9_-]{1,32}";
    private static final String ID = "[1-9][0-9]{0,17}";
    private static final Pattern READ = Pattern.compile(
            "/(?:products(?:/" + SKU + ")?|carts/" + ID + "|orders/" + ID + ")");
    private static final Pattern ITEM = Pattern.compile("/carts/" + ID + "/items/" + SKU);
    private static final Set<String> POSTS = Set.of("/carts", "/cart/price", "/orders");

    static boolean allowed(String method, String path) {
        return switch (method) {
            case "GET" -> READ.matcher(path).matches();
            case "POST" -> POSTS.contains(path);
            case "PUT" -> ITEM.matcher(path).matches();
            default -> false;
        };
    }

    static boolean safeToReplay(String method, String path) {
        return allowed(method, path) && ("GET".equals(method)
                || ("POST".equals(method) && "/cart/price".equals(path)));
    }
}
