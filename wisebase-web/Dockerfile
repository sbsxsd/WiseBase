# ============================================================
# WiseBase 前端镜像：Node 构建静态资源 + Nginx 托管并反代网关
# ============================================================
FROM node:20-alpine AS build

WORKDIR /app
# 先装依赖，利用层缓存
COPY package.json package-lock.json ./
RUN npm ci

COPY . .
RUN npm run build

FROM nginx:1.27-alpine

# 入口统一：/api 反代 gateway，其余交给 history 路由
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html

EXPOSE 80

# 显式用 127.0.0.1：容器内 localhost 可能优先解析为 ::1（IPv6），
# 而自定义 nginx.conf 只监听 IPv4，会导致健康检查假失败（compose --wait 判 unhealthy）
HEALTHCHECK --interval=15s --timeout=5s --start-period=10s --retries=5 \
    CMD wget -q -O /dev/null http://127.0.0.1/ || exit 1
