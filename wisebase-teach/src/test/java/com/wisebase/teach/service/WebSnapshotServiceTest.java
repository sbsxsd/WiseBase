package com.wisebase.teach.service;

import com.wisebase.teach.config.TeachMinioProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 原文快照 Key 规则与空内容降级回归。
 */
class WebSnapshotServiceTest {

    private final WebSnapshotService service = new WebSnapshotService(null, new TeachMinioProperties());

    @Test
    void keyIsDeterministicPerTenantAndUrl() {
        String key = WebSnapshotService.keyOf(7L, "https://example.com/a");
        assertEquals(key, WebSnapshotService.keyOf(7L, "https://example.com/a"), "同租户同页面复用同一对象");
        assertTrue(key.startsWith("teach/snapshot/7/"), "按租户分目录");
        assertTrue(key.endsWith(".html"));
        assertNotEquals(key, WebSnapshotService.keyOf(8L, "https://example.com/a"), "跨租户隔离");
        assertNotEquals(key, WebSnapshotService.keyOf(7L, "https://example.com/b"), "不同页面不同对象");
    }

    @Test
    void missingTenantFallsBackToPublicDirectory() {
        assertTrue(WebSnapshotService.keyOf(null, "https://example.com/x").startsWith("teach/snapshot/0/"));
    }

    @Test
    void blankContentOrUrlIsSkippedWithoutCallingStorage() {
        assertNull(service.capture(1L, "https://example.com/a", ""));
        assertNull(service.capture(1L, " ", "<p>正文</p>"));
        assertNull(service.capture(1L, "https://example.com/a", null));
        assertNull(service.capture(1L, null, "<p>正文</p>"));
    }
}
