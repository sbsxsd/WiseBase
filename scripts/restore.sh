#!/usr/bin/env bash
# ============================================================
# WiseBase 恢复脚本（备份不演练等于没备份——用它做真实恢复验证）
#
# 用法：./scripts/restore.sh <mysql-sql.gz> <rustfs.tar.gz>
#   例：./scripts/restore.sh backups/mysql-20261215-030000.sql.gz backups/rustfs-20261215-030000.tar.gz
#
# 行为：
#   1. MySQL：整库导入（恢复快照时刻的全量状态）
#   2. RustFS：停容器 -> 清空并解包数据卷 -> 起容器（对象存储替换为快照状态）
#   3. Milvus/ES 不恢复：重新上传文档走 ingest 管道即可重建向量与索引
# ============================================================
set -euo pipefail
cd "$(dirname "$0")/.."

MYSQL_DUMP=${1:?用法: restore.sh <mysql-sql.gz> <rustfs.tar.gz>}
RUSTFS_BK=${2:?用法: restore.sh <mysql-sql.gz> <rustfs.tar.gz>}
[ -f "$MYSQL_DUMP" ]  || { echo "找不到 $MYSQL_DUMP";  exit 1; }
[ -f "$RUSTFS_BK" ]   || { echo "找不到 $RUSTFS_BK";   exit 1; }

if [ -f docker/.env ]; then
  MYSQL_ROOT_PASSWORD=$(grep -E '^MYSQL_ROOT_PASSWORD=' docker/.env | head -n1 | cut -d= -f2- | tr -d '\r')
fi
: "${MYSQL_ROOT_PASSWORD:?请在 docker/.env 中配置 MYSQL_ROOT_PASSWORD}"

echo "[$(date '+%F %T')] 恢复 MySQL: $MYSQL_DUMP"
gunzip -c "$MYSQL_DUMP" | docker compose -f docker/compose-app.yml exec -T mysql \
  mysql -uroot -p"$MYSQL_ROOT_PASSWORD"

echo "[$(date '+%F %T')] 停止 RustFS 并恢复数据卷: $RUSTFS_BK"
docker compose -f docker/compose-app.yml stop rustfs
docker run --rm \
  -v wisebase-app_rustfs-data:/data \
  -v "$(cd "$(dirname "$RUSTFS_BK")" && pwd)":/backup:ro \
  alpine sh -c "rm -rf /data/* 2>/dev/null || true; tar xzf /backup/$(basename "$RUSTFS_BK") -C /data"
docker compose -f docker/compose-app.yml start rustfs

echo "[$(date '+%F %T')] 恢复完成。建议核对："
echo "  1) mysql: docker compose -f docker/compose-app.yml exec mysql mysql -uroot -p\"\$MYSQL_ROOT_PASSWORD\" -e 'show databases;'"
echo "  2) rustfs: 容器健康后抽查文档详情页可打开、teach 快照可下载"
echo "  3) Milvus/ES: 重新上传任一文档验证 ingest 管道与检索正常"
