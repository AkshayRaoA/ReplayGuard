package io.replayguard.engine;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CapturePolicyTest {
    @Test
    void defaultShopRoutesRetainOriginalSafetyRules() {
        var policy = new CapturePolicy("");
        assertTrue(policy.allowed("GET", "/products/SKU01"));
        assertTrue(policy.allowed("POST", "/orders"));
        assertFalse(policy.safeToReplay("POST", "/orders"));
        assertTrue(policy.safeToReplay("POST", "/cart/price"));
        assertFalse(policy.allowed("GET", "/api/v1/catalog"));
    }

    @Test
    void configuredExactRoutesReplaceShopAndAllowGetOnly() {
        var policy = new CapturePolicy("/api/v1/catalog, /api/v1/catalog/BK001");
        assertTrue(policy.safeToReplay("GET", "/api/v1/catalog"));
        assertTrue(policy.allowed("GET", "/api/v1/catalog/BK001"));
        for (String method : new String[]{"POST","PUT","PATCH","DELETE","HEAD","OPTIONS"}) {
            assertFalse(policy.allowed(method, "/api/v1/catalog"));
        }
        for (String path : new String[]{"/products","/api/v1/catalog/BK002","/api/v1/catalog/",
                "/api/v1/catalog/../admin","/api/v1/catalog%2FBK001","//api/v1/catalog"}) {
            assertFalse(policy.allowed("GET", path));
        }
    }

    @Test
    void rejectsInvalidConfiguration() {
        for (String routes : new String[]{"/","//host","https://example.com/path","/a/../b",
                "/a?x=1","/a#part","/a%2Fb","/a/*","/a,","/a,/a","/a\\b",",","/a//b"}) {
            assertThrows(IllegalArgumentException.class, () -> new CapturePolicy(routes), routes);
        }
    }
}
