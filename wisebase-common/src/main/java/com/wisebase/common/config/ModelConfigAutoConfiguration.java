package com.wisebase.common.config;

import com.wisebase.common.modelconfig.ApiKeyCipher;
import com.wisebase.common.modelconfig.ModelConfigProperties;
import com.wisebase.common.modelconfig.ModelConfigProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 模型配置运行时自动装配：管理后台维护的 model_config 在 chat/kb 生效。
 *
 * <p>仅在 JDBC 可用时装配（common 以 optional 依赖 spring-jdbc）；
 * 未配置数据源时 {@link ModelConfigProvider} 保持空结果，调用方回退 yml。
 */
@AutoConfiguration(after = JdbcTemplateAutoConfiguration.class)
@ConditionalOnClass(JdbcTemplate.class)
@EnableConfigurationProperties(ModelConfigProperties.class)
public class ModelConfigAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ApiKeyCipher apiKeyCipher(ModelConfigProperties properties) {
        return new ApiKeyCipher(properties.getApiKeySecret());
    }

    @Bean
    @ConditionalOnMissingBean
    public ModelConfigProvider modelConfigProvider(ObjectProvider<JdbcTemplate> jdbcTemplateProvider,
                                                   ApiKeyCipher apiKeyCipher,
                                                   ModelConfigProperties properties) {
        return new ModelConfigProvider(jdbcTemplateProvider.getIfAvailable(), apiKeyCipher, properties);
    }
}
