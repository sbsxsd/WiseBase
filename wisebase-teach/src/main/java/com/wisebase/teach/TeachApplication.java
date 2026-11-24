package com.wisebase.teach;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 教学知识库服务启动类。
 *
 * <p>P0 范围：学习目标澄清 → 讲解文档大纲 → 分章生成 → HTML 阅读。
 * 外部权威检索默认关闭（wisebase.teach.research.enabled=false）。
 */
@SpringBootApplication
@MapperScan("com.wisebase.teach.mapper")
public class TeachApplication {

    public static void main(String[] args) {
        SpringApplication.run(TeachApplication.class, args);
    }
}
