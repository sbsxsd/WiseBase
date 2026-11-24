package com.wisebase.teach.service;

import com.wisebase.teach.dto.IntentSuggestRequest;
import com.wisebase.teach.dto.IntentSuggestVO;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * P0 文档意图识别骨架：给出保守建议，不调用 LLM。
 *
 * <p>P1 接入文档摘要后，替换为 LLM + JSON Schema 输出。
 */
@Service
public class IntentService {

    public IntentSuggestVO suggest(IntentSuggestRequest request) {
        Long docId = request.getDocIds() == null || request.getDocIds().isEmpty()
                ? null : request.getDocIds().get(0);
        IntentSuggestVO vo = new IntentSuggestVO();
        vo.setDocId(docId);
        vo.setContentType("技术资料");
        vo.setConfidence(0.6);
        vo.setActions(List.of(
                new IntentSuggestVO.Action("EXPLAIN", "整理成通俗讲解文档"),
                new IntentSuggestVO.Action("MATERIAL", "作为学习素材，并补充权威资料"),
                new IntentSuggestVO.Action("ARCHIVE", "仅存档，不生成")
        ));
        vo.setQuestion("这份资料看起来是技术学习资料，需要我基于它生成一份讲解文档吗？");
        return vo;
    }
}
