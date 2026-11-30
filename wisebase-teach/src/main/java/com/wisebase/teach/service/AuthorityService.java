package com.wisebase.teach.service;

import com.wisebase.teach.config.TeachProperties;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 权威域名分级：从 classpath:authority-domains.yml 加载计算机/AI 白名单，域名 → 等级。
 *
 * <p>等级：1 官方文档/标准组织、2 学术/权威机构、3 知名社区、4 一般网页；
 * 命中不到时取 {@code wisebase.teach.authority.default-level}（默认 4）。
 */
@Slf4j
@Service
public class AuthorityService {

    private final TeachProperties properties;
    private final ResourceLoader resourceLoader;
    private final Map<String, Integer> levelByDomain = new LinkedHashMap<>();
    private final int defaultLevel;

    public AuthorityService(TeachProperties properties, ResourceLoader resourceLoader) {
        this.properties = properties;
        this.resourceLoader = resourceLoader;
        this.defaultLevel = properties.getAuthority().getDefaultLevel();
    }

    @PostConstruct
    public void load() {
        String path = properties.getAuthority().getConfigPath();
        try {
            Resource resource = resourceLoader.getResource(path);
            if (!resource.exists()) {
                log.warn("[teach-authority] 权威域名配置不存在 path={}，全部按 {} 级处理", path, defaultLevel);
                return;
            }
            try (InputStream in = resource.getInputStream()) {
                parseInto(levelByDomain, in);
            }
            log.info("[teach-authority] 已加载权威域名 {} 条", levelByDomain.size());
        } catch (Exception e) {
            log.warn("[teach-authority] 权威域名配置解析失败 path={}，全部按 {} 级处理: {}",
                    path, defaultLevel, e.getMessage());
        }
    }

    /** 包的可见性便于单元测试：把 YAML 结构解析进目标 Map */
    @SuppressWarnings("unchecked")
    Map<String, Integer> parseInto(Map<String, Integer> target, InputStream in) {
        Object root = new Yaml().load(in);
        Map<String, Object> authority = path(root, "wisebase", "teach", "authority");
        if (authority == null) {
            return target;
        }
        Object subjectsNode = authority.get("subjects");
        if (!(subjectsNode instanceof Map<?, ?> subjects)) {
            return target;
        }
        for (Object entriesNode : subjects.values()) {
            if (!(entriesNode instanceof List<?> entries)) {
                continue;
            }
            for (Object entryNode : entries) {
                if (!(entryNode instanceof Map<?, ?> entry)) {
                    continue;
                }
                Object domain = entry.get("domain");
                Object level = entry.get("level");
                if (domain == null || level == null) {
                    continue;
                }
                try {
                    target.put(String.valueOf(domain).trim().toLowerCase(), Integer.parseInt(String.valueOf(level)));
                } catch (NumberFormatException ignored) {
                    // 非法等级条目跳过，不影响其余白名单
                }
            }
        }
        return target;
    }

    /** 按 URL 判定等级（无法解析域名时按默认等级） */
    public int levelOfUrl(String url) {
        return levelOfHost(hostOf(url));
    }

    /** 按域名判定等级，取最长后缀匹配，避免 sub.docs.python.org 误配到更短规则 */
    public int levelOfHost(String host) {
        if (host == null || host.isBlank() || levelByDomain.isEmpty()) {
            return defaultLevel;
        }
        String normalized = host.toLowerCase();
        int bestLength = -1;
        int level = defaultLevel;
        for (Map.Entry<String, Integer> entry : levelByDomain.entrySet()) {
            String domain = entry.getKey();
            if ((normalized.equals(domain) || normalized.endsWith("." + domain))
                    && domain.length() > bestLength) {
                bestLength = domain.length();
                level = entry.getValue();
            }
        }
        return level;
    }

    /** 检索时作为 include_domains 的白名单 */
    public List<String> domains() {
        return Collections.unmodifiableList(new ArrayList<>(levelByDomain.keySet()));
    }

    /** 等级 1/2 视为可独立支撑结论，3/4 需要显式标注 */
    public boolean official(int level) {
        return level <= 2;
    }

    int defaultLevel() {
        return defaultLevel;
    }

    static String hostOf(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            return URI.create(url.trim()).getHost();
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> path(Object root, String... keys) {
        Object current = root;
        for (String key : keys) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(key);
        }
        return current instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }
}
