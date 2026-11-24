package com.wisebase.kb.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 知识库类型：USER=用户知识库；RESEARCH=教学研究素材库（租户共享，不出现在普通列表）。
 */
@Getter
@RequiredArgsConstructor
public enum KbType {

    USER("USER"),
    RESEARCH("RESEARCH");

    @EnumValue
    private final String value;
}
