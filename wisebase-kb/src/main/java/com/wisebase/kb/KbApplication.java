package com.wisebase.kb;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 知识库服务启动类：文档 / 切片 / 向量化 / 混合检索
 */
@SpringBootApplication
@MapperScan("com.wisebase.kb.mapper")
public class KbApplication {

    public static void main(String[] args) {
        SpringApplication.run(KbApplication.class, args);
    }
}
