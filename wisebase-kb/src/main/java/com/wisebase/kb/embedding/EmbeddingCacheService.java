package com.wisebase.kb.embedding;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * Embedding 内容 hash 缓存（W8 健壮性补强 P1-10）。
 *
 * <p>动机：文档重跑（切片参数变更/手动重试/管道重试）会对相同内容重复调用 Embedding API，
 * 重复外呼、重复计费。按「切片内容 SHA-256 + 模型」缓存向量，命中直接复用。
 *
 * <p>实现：Redis String，value 为 float[] 的 Base64 编码（1024 维约 5.5KB），
 * key 为 {@code wisebase:emb:{model}:{sha256}}，TTL 默认 30 天防 key 无限膨胀。
 * 内容不变则向量不变，跨文档同内容也可复用；删除文档不清理缓存（内容级缓存）。
 */
@Slf4j
@Service
public class EmbeddingCacheService {

    private static final String KEY_PREFIX = "wisebase:emb:";

    /** 缓存 TTL：重跑密集期集中在短期内，30 天足够覆盖且避免 key 永久膨胀 */
    private static final Duration TTL = Duration.ofDays(30);

    private final StringRedisTemplate redisTemplate;

    /** 缓存 key 带模型名隔离：换模型后旧缓存不误用 */
    private final String model;

    public EmbeddingCacheService(StringRedisTemplate redisTemplate,
                                 @Value("${spring.ai.openai.embedding.options.model:BAAI/bge-m3}") String model) {
        this.redisTemplate = redisTemplate;
        this.model = model;
    }

    /** 切片内容 SHA-256（64 位 hex 小写），作为缓存主键 */
    public static String sha256Hex(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            // JVM 规范强制要求支持 SHA-256，不会发生
            throw new IllegalStateException(e);
        }
    }

    /**
     * 批量读缓存：返回与 hashes 等长的列表，命中位为向量，未命中位为 null。
     * hashes 中 null 元素（存量切片无 hash）直接视为未命中。
     */
    public List<float[]> getCached(List<String> hashes) {
        List<float[]> result = new ArrayList<>(hashes.size());
        if (hashes.stream().noneMatch(h -> h != null)) {
            for (int i = 0; i < hashes.size(); i++) {
                result.add(null);
            }
            return result;
        }
        List<String> keys = new ArrayList<>(hashes.size());
        for (String hash : hashes) {
            keys.add(hash == null ? null : key(hash));
        }
        List<String> values = redisTemplate.opsForValue().multiGet(keys);
        for (int i = 0; i < hashes.size(); i++) {
            String v = values == null ? null : values.get(i);
            result.add(v == null ? null : decode(v));
        }
        return result;
    }

    /** 批量写缓存：null hash / null 向量跳过；Redis 异常不影响主流程（仅告警） */
    public void putAll(List<String> hashes, List<float[]> vectors) {
        for (int i = 0; i < hashes.size(); i++) {
            String hash = hashes.get(i);
            float[] vector = vectors.get(i);
            if (hash == null || vector == null) {
                continue;
            }
            try {
                redisTemplate.opsForValue().set(key(hash), encode(vector), TTL);
            } catch (Exception e) {
                log.warn("[Embedding缓存] 写入失败 hash={}，不影响主流程: {}", hash, e.getMessage());
            }
        }
    }

    private String key(String hash) {
        return KEY_PREFIX + model + ":" + hash;
    }

    /** float[] → Base64（little-endian） */
    private String encode(float[] vector) {
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : vector) {
            buffer.putFloat(v);
        }
        return Base64.getEncoder().encodeToString(buffer.array());
    }

    /** Base64 → float[]；损坏数据按未命中处理 */
    private float[] decode(String base64) {
        try {
            ByteBuffer buffer = ByteBuffer.wrap(Base64.getDecoder().decode(base64)).order(ByteOrder.LITTLE_ENDIAN);
            float[] vector = new float[buffer.remaining() / 4];
            for (int i = 0; i < vector.length; i++) {
                vector[i] = buffer.getFloat();
            }
            return vector;
        } catch (Exception e) {
            log.warn("[Embedding缓存] 缓存值解析失败，按未命中处理: {}", e.getMessage());
            return null;
        }
    }
}
