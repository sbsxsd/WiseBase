#!/usr/bin/env bash
# ============================================================
# WiseBase 全栈备份（在部署机上运行，需 docker compose 可用）
#   1. MySQL 全库一致快照（--single-transaction）
#   2. RustFS 对象存储数据卷（文档派生对象 / teach 快照 / 研究素材）
#
# 设计取舍：Milvus/ES 数据卷不备份——向量与索引均可由 kb 文档重新
# ingest + 重建索引派生，属于可再生数据；有状态源头只有 MySQL 和 RustFS。
#
# 用法：./scripts/backup.sh
# 定时（crontab，每天 03:00）：0 3 * * * /opt/wisebase/scripts/backup.sh >> /var/log/wisebase-backup.log 2>&1
# ============================================================
set -euo pipefail
cd "$(dirname "$0")/.."   # 仓库根目录

ENV_FILE=docker/.env
BACKUP_DIR=${BACKUP_DIR:-./backups}
KEEP=7                    # 各类备份保留份数
STAMP=$(date +%Y%m%d-%H%M%S)

mkdir -p "$BACKUP_DIR"

# 从 docker/.env 读取 MySQL root 密码（兼容 CRLF 行尾）
if [ -f "$ENV_FILE" ]; then
  MYSQL_ROOT_PASSWORD=$(grep -E '^MYSQL_ROOT_PASSWORD=' "$ENV_FILE" | head -n1 | cut -d= -f2- | tr -d '\r')
fi
: "${MYSQL_ROOT_PASSWORD:?请在 docker/.env 中配置 MYSQL_ROOT_PASSWORD}"

echo "[$(date '+%F %T')] 开始备份 -> $BACKUP_DIR"

# 1) MySQL 全库
docker compose -f docker/compose-app.yml exec -T mysql \
  mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" \
  --all-databases --single-transaction --routines --triggers --events \
  | gzip > "$BACKUP_DIR/mysql-$STAMP.sql.gz"
echo "MySQL 快照完成: mysql-$STAMP.sql.gz ($(du -h "$BACKUP_DIR/mysql-$STAMP.sql.gz" | cut -f1))"

# 2) RustFS 数据卷（compose 项目名 wisebase-app，卷名自动带前缀）
docker run --rm \
  -v wisebase-app_rustfs-data:/data:ro \
  -v "$(cd "$BACKUP_DIR" && pwd)":/backup \
  alpine tar czf "/backup/rustfs-$STAMP.tar.gz" -C /data .
echo "RustFS 卷快照完成: rustfs-$STAMP.tar.gz ($(du -h "$BACKUP_DIR/rustfs-$STAMP.tar.gz" | cut -f1))"

# 3) 轮转清理：各保留最近 KEEP 份
ls -1t "$BACKUP_DIR"/mysql-*.sql.gz  2>/dev/null | tail -n +$((KEEP + 1)) | xargs -r rm -f
ls -1t "$BACKUP_DIR"/rustfs-*.tar.gz 2>/dev/null | tail -n +$((KEEP + 1)) | xargs -r rm -f

echo "[$(date '+%F %T')] 备份完成（各保留最近 $KEEP 份）"
