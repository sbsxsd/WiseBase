package com.wisebase.chat.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * kb 服务地址配置（检索 + 知识库校验走 HTTP）
 */
@Data
@Component
@ConfigurationProperties(prefix = "wisebase.search")
public class SearchProperties {

    /** kb 服务基础地址 */
    private String baseUrl;
}
