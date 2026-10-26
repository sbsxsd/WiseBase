package com.wisebase.kb;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 知识库服务启动类：文档 / 切片 / 向量化 / 混合检索 / 三端一致性对账
 */
@SpringBootApplication
@EnableScheduling
@MapperScan("com.wisebase.kb.mapper")
public class KbApplication {

    public static void main(String[] args) {
        SpringApplication.run(KbApplication.class, args);
    }
}
