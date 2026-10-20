package com.wisebase.chat;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 对话服务启动类：会话 / RAG 链路 / SSE 流式 / 引用溯源
 */
@SpringBootApplication
@MapperScan("com.wisebase.chat.mapper")
public class ChatApplication {

    public static void main(String[] args) {
        SpringApplication.run(ChatApplication.class, args);
    }
}
