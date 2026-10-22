# =====================================================================
# Elasticsearch 8.13.4 + IK 中文分词插件
#
# 为什么需要自建镜像：
#   1. 官方 elasticsearch 镜像不含任何分词插件，而 ik 是中文 BM25 检索的必需品
#      （ES 默认分词器会把"混合检索"切成单字，召回质量极差）；
#   2. medcl/elasticsearch-analysis-ik 的 GitHub Release 在国内网络不可达
#      （实测直连与多个 gh 代理均 404/超时），故改用 INFINI Labs 国内镜像源。
#      下载的插件与官方 IK Analyzer 一致：分析器名为 ik_max_word / ik_smart，
#      plugin-descriptor.properties 中 elasticsearch.version=8.13.4，与本镜像严格匹配。
#
# 构建：docker build -t wisebase-es:8.13.4 docker/es
# 校验：docker run --rm --entrypoint bin/elasticsearch-plugin wisebase-es:8.13.4 list
# =====================================================================
FROM elasticsearch:8.13.4

ARG IK_VERSION=8.13.4
ARG IK_URL=https://release.infinilabs.com/analysis-ik/stable/elasticsearch-analysis-ik-${IK_VERSION}.zip

# 安装插件需要写入 plugins 目录，切到 root
USER root

RUN set -eux; \
    curl -fsSL --retry 3 --retry-delay 2 --connect-timeout 20 -o /tmp/ik.zip "${IK_URL}"; \
    /usr/share/elasticsearch/bin/elasticsearch-plugin install --batch "file:///tmp/ik.zip"; \
    rm -f /tmp/ik.zip; \
    chown -R elasticsearch:root /usr/share/elasticsearch/plugins; \
    ls -l /usr/share/elasticsearch/plugins

# 恢复镜像默认用户（uid=1000, gid=0）
USER 1000:0
