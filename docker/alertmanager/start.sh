#!/bin/sh
# ============================================================
# Alertmanager 启动脚本：从环境变量生成运行时配置
# （镜像为 busybox 基底，密钥不落仓库；未配置的通知渠道自动跳过）
# ============================================================
set -e
mkdir -p /tmp/am

cat > /tmp/am/alertmanager.yml <<EOF
global:
  resolve_timeout: 5m
  smtp_from: '${ALERT_SMTP_FROM:-alertmanager@localhost}'
  smtp_smarthost: '${ALERT_SMTP_SMARTHOST:-localhost:587}'
  smtp_require_tls: ${ALERT_SMTP_TLS:-true}

route:
  receiver: default
  group_by: [alertname, job]
  group_wait: 30s
  group_interval: 5m
  repeat_interval: 4h
  routes:
    # critical（服务不可达/5xx/LLM 失败率）更快重发
    - matchers: [ 'severity="critical"' ]
      receiver: default
      repeat_interval: 2h

receivers:
  - name: default
EOF

# 邮件通知（配置 ALERT_SMTP_TO 后启用；587+STARTTLS 为默认形态）
if [ -n "$ALERT_SMTP_TO" ]; then
cat >> /tmp/am/alertmanager.yml <<EOF
    email_configs:
      - to: '${ALERT_SMTP_TO}'
        auth_username: '${ALERT_SMTP_USER:-}'
        auth_password: '${ALERT_SMTP_PASSWORD:-}'
EOF
fi

# 通用 Webhook（配置 ALERT_WEBHOOK_URL 后启用，推送 AM 原生 JSON；
# 对接飞书/钉钉自定义机器人需套一层格式适配器）
if [ -n "$ALERT_WEBHOOK_URL" ]; then
cat >> /tmp/am/alertmanager.yml <<EOF
    webhook_configs:
      - url: '${ALERT_WEBHOOK_URL}'
        send_resolved: true
EOF
fi

exec /bin/alertmanager \
  --config.file=/tmp/am/alertmanager.yml \
  --storage.path=/alertmanager \
  --web.listen-address=:9093
