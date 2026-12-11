# ============================================================
# WiseBase 后端通用镜像（7 个 Spring Boot 服务共用一个 Dockerfile）
# 构建示例：
#   docker build --build-arg SERVICE=gateway -t wisebase/gateway:local .
#   docker build --build-arg SERVICE=kb      -t wisebase/kb:local .
# SERVICE 取值为模块名后缀：auth / kb / chat / agent / teach / admin / gateway
# ============================================================

# ---------- 构建阶段 ----------
FROM maven:3.9-eclipse-temurin-17 AS build

ARG SERVICE
WORKDIR /build

# 先只拷贝所有模块的 pom：依赖变动少，命中缓存后无需重复下载
COPY pom.xml ./
COPY wisebase-common/pom.xml wisebase-common/
COPY wisebase-auth/pom.xml wisebase-auth/
COPY wisebase-kb/pom.xml wisebase-kb/
COPY wisebase-chat/pom.xml wisebase-chat/
COPY wisebase-agent/pom.xml wisebase-agent/
COPY wisebase-teach/pom.xml wisebase-teach/
COPY wisebase-admin/pom.xml wisebase-admin/
COPY wisebase-gateway/pom.xml wisebase-gateway/

# 预热依赖（-am 同时解析 common），该层在源码变化时仍可复用
RUN mvn -B -q -pl "wisebase-${SERVICE}" -am -DskipTests dependency:go-offline

# 再拷贝源码：只拷贝目标服务与 common（-am 会跳过其他模块）
COPY wisebase-common/src wisebase-common/src
COPY wisebase-${SERVICE}/src wisebase-${SERVICE}/src

# 单元测试交给 CI，镜像只负责打包
RUN mvn -B -q -pl "wisebase-${SERVICE}" -am -DskipTests package

# ---------- 运行阶段 ----------
FROM eclipse-temurin:17-jre-jammy

ARG SERVICE
# curl 供 compose healthcheck 调用 /actuator/health
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -r app && useradd -r -g app app

WORKDIR /app
# Sentinel 日志目录：Sentinel 1.8.8 只读系统属性 csp.sentinel.log.dir（不认 SENTINEL_LOG_DIR 环境变量），
# 非 root 用户对 ~/logs/csp 无写权限，显式指向 /app/logs/csp（Dockerfile 已预建并归属 app）
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai -Dcsp.sentinel.log.dir=/app/logs/csp"

COPY --from=build --chown=app:app /build/wisebase-${SERVICE}/target/wisebase-${SERVICE}-*.jar /app/app.jar

# Sentinel 运行时需写规则/指标日志，预建目录并归属 app 用户（必须在切 USER 前完成）
RUN mkdir -p /app/logs/csp && chown -R app:app /app/logs

USER app
EXPOSE 8080 8081 8082 8083 8084 8085 8086

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
