package com.wisebase.kb.storage;

import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.kb.config.MinioProperties;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.Result;
import io.minio.StatObjectArgs;
import io.minio.http.Method;
import io.minio.messages.Item;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 文档对象存储服务（基于 MinIO）。
 *
 * <p>对象 Key 约定：{@code {tenantId}/{kbId}/{uuid}_{fileName}}，
 * 前缀带租户与知识库，便于排查与按前缀批量清理。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinioStorageService {

    private final MinioClient minioClient;
    private final MinioProperties properties;

    /**
     * 上传对象
     *
     * @param objectKey    对象 Key
     * @param inputStream  输入流
     * @param size         字节数，未知传 -1（会退化为分片上传，性能略低）
     * @param contentType  MIME 类型，可为空
     */
    public void upload(String objectKey, InputStream inputStream, long size, String contentType) {
        try {
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(objectKey)
                    .stream(inputStream, size, -1)
                    .contentType(contentType == null ? "application/octet-stream" : contentType)
                    .build());
            log.info("[对象存储] 上传成功 key={}, size={}", objectKey, size);
        } catch (Exception e) {
            log.error("[对象存储] 上传失败 key={}", objectKey, e);
            throw new BusinessException(ErrorCode.FILE_STORAGE_ERROR, "文件上传失败：" + e.getMessage());
        }
    }

    /**
     * 下载对象，调用方负责关闭返回的流
     */
    public InputStream download(String objectKey) {
        try {
            GetObjectResponse response = minioClient.getObject(GetObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(objectKey)
                    .build());
            log.debug("[对象存储] 下载成功 key={}", objectKey);
            return response;
        } catch (Exception e) {
            log.error("[对象存储] 下载失败 key={}", objectKey, e);
            throw new BusinessException(ErrorCode.FILE_STORAGE_ERROR, "文件读取失败：" + e.getMessage());
        }
    }

    /**
     * 删除对象。对象不存在不视为错误（保证删除接口幂等）。
     */
    public void delete(String objectKey) {
        try {
            minioClient.removeObject(RemoveObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(objectKey)
                    .build());
            log.info("[对象存储] 删除成功 key={}", objectKey);
        } catch (Exception e) {
            log.error("[对象存储] 删除失败 key={}", objectKey, e);
            throw new BusinessException(ErrorCode.FILE_STORAGE_ERROR, "文件删除失败：" + e.getMessage());
        }
    }

    /** 对象是否存在 */
    public boolean exists(String objectKey) {
        try {
            minioClient.statObject(StatObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(objectKey)
                    .build());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 生成预签名下载链接（供前端直接下载，避免文件流经业务服务） */
    public String presignedUrl(String objectKey) {
        try {
            return minioClient.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                    .method(Method.GET)
                    .bucket(properties.getBucket())
                    .object(objectKey)
                    .expiry(properties.getPresignExpirySeconds(), TimeUnit.SECONDS)
                    .build());
        } catch (Exception e) {
            log.error("[对象存储] 生成预签名链接失败 key={}", objectKey, e);
            throw new BusinessException(ErrorCode.FILE_STORAGE_ERROR, "生成下载链接失败");
        }
    }

    /**
     * 按前缀列出对象 Key（三端对账巡检用，recursive 全量遍历该前缀下的对象）。
     * prefix 传空串列出整个 bucket。
     */
    public List<String> listByPrefix(String prefix) {
        List<String> keys = new ArrayList<>();
        try {
            Iterable<Result<Item>> results = minioClient.listObjects(ListObjectsArgs.builder()
                    .bucket(properties.getBucket())
                    .prefix(prefix == null ? "" : prefix)
                    .recursive(true)
                    .build());
            for (Result<Item> result : results) {
                Item item = result.get();
                if (!item.isDir() && item.objectName() != null) {
                    keys.add(item.objectName());
                }
            }
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.FILE_STORAGE_ERROR, "列出对象失败：" + e.getMessage());
        }
        return keys;
    }
}
