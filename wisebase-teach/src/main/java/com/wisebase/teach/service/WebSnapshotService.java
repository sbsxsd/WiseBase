package com.wisebase.teach.service;

import com.wisebase.teach.config.TeachMinioProperties;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.http.Method;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;

/**
 * 网页原文快照存储（P1-B）。
 *
 * <p>快照写入教学专用桶，Key 由「租户 + canonical URL」确定：
 * 同一租户下同一页面重复引用只覆盖同一个对象，避免重复占用存储。
 * 快照只是引用证据的增强项，写入失败返回 null 并由上层降级（引用仍保留原始 URL）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WebSnapshotService {

    private static final String PREFIX = "teach/snapshot/";

    private final MinioClient teachMinioClient;
    private final TeachMinioProperties properties;

    /**
     * 写入清洗后的网页 HTML 快照。
     *
     * @param tenantId     租户 ID，为空时归入 0 号公共目录
     * @param canonicalUrl 规范化 URL，作为快照去重依据
     * @param html         清洗后的安全 HTML
     * @return 对象 Key；内容为空或写入失败返回 null
     */
    public String capture(Long tenantId, String canonicalUrl, String html) {
        if (canonicalUrl == null || canonicalUrl.isBlank() || html == null || html.isBlank()) {
            return null;
        }
        String key = keyOf(tenantId, canonicalUrl);
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        try {
            teachMinioClient.putObject(PutObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(key)
                    .stream(new ByteArrayInputStream(bytes), bytes.length, -1)
                    .contentType("text/html; charset=utf-8")
                    .build());
            log.info("[teach-snapshot] 快照写入成功 key={}, size={}", key, bytes.length);
            return key;
        } catch (Exception e) {
            log.warn("[teach-snapshot] 快照写入失败，降级保留原始 URL key={}: {}", key, e.getMessage());
            return null;
        }
    }

    /**
     * 生成快照预签名 GET 链接（来源面板「查看原文快照」用，短时效直接访问 MinIO）。
     *
     * @throws IllegalStateException 生成失败时抛出，由上层转业务异常
     */
    public String presignedUrl(String snapshotKey) {
        if (snapshotKey == null || snapshotKey.isBlank()) {
            throw new IllegalArgumentException("快照 Key 为空");
        }
        try {
            return teachMinioClient.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                    .method(Method.GET)
                    .bucket(properties.getBucket())
                    .object(snapshotKey)
                    .expiry(Math.max(60, properties.getPresignExpirySeconds()), TimeUnit.SECONDS)
                    .build());
        } catch (Exception e) {
            log.warn("[teach-snapshot] 预签名链接生成失败 key={}: {}", snapshotKey, e.getMessage());
            throw new IllegalStateException("快照链接生成失败", e);
        }
    }

    /** 快照对象 Key：teach/snapshot/{tenantId|0}/{sha256(canonicalUrl)}.html */
    static String keyOf(Long tenantId, String canonicalUrl) {
        long tenant = tenantId == null ? 0L : tenantId;
        return PREFIX + tenant + "/" + sha256(canonicalUrl) + ".html";
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("快照 Key 计算失败", e);
        }
    }
}
