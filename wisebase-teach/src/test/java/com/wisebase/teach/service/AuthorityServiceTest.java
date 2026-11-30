package com.wisebase.teach.service;

import com.wisebase.teach.config.TeachProperties;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 权威域名分级回归：白名单加载、后缀匹配与默认等级。
 */
class AuthorityServiceTest {

    private AuthorityService service() {
        AuthorityService service = new AuthorityService(new TeachProperties(), new DefaultResourceLoader());
        service.load();
        return service;
    }

    @Test
    void loadsConfiguredDomains() {
        assertEquals(1, service().levelOfHost("docs.python.org"));
        assertEquals(2, service().levelOfHost("arxiv.org"));
        assertEquals(3, service().levelOfHost("stackoverflow.com"));
    }

    @Test
    void matchesSubdomainsByLongestSuffix() {
        AuthorityService service = service();
        assertEquals(1, service.levelOfHost("de.docs.python.org"), "子域名应命中白名单");
        assertEquals(4, service.levelOfHost("example.com"), "未命中按默认等级");
    }

    @Test
    void resolvesFromUrl() {
        assertEquals(1, service().levelOfUrl("https://pytorch.org/docs/stable/index.html"));
        assertEquals(4, service().levelOfUrl("not-a-url"));
    }
}
