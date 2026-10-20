package com.wisebase.kb.service;

import com.wisebase.common.result.PageResult;
import com.wisebase.kb.dto.ChunkVO;
import com.wisebase.kb.dto.DocumentQuery;
import com.wisebase.kb.dto.DocumentVO;
import com.wisebase.kb.entity.KbDocument;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 文档服务
 */
public interface DocumentService {

    /** 上传文档：落对象存储 → 落库 → 触发解析切片（第 5 周改为投递 MQ） */
    DocumentVO upload(Long kbId, MultipartFile file);

    PageResult<DocumentVO> page(Long kbId, DocumentQuery query);

    /** 查看某文档的切片明细，用于验证切片效果与检索调试 */
    List<ChunkVO> chunks(Long docId);

    /** 手动重试处理失败的文档 */
    void retry(Long docId);

    /** 删除文档：软删记录 + 物理删切片 + 删对象存储文件 */
    void delete(Long docId);

    /** 校验文档属于当前租户并返回实体，跨租户一律按"不存在"处理 */
    KbDocument requireOwned(Long docId);
}
