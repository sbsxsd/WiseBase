package com.wisebase.common.result;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

import java.io.Serializable;

/**
 * 分页查询基类：各业务的查询条件 DTO 继承本类。
 *
 * <p>上限保护：pageSize 最大 200，防止恶意大分页拖垮数据库。
 */
@Data
public class PageQuery implements Serializable {

    /** 页码，从 1 开始 */
    @Min(value = 1, message = "页码不能小于 1")
    private long pageNum = 1;

    /** 每页条数 */
    @Min(value = 1, message = "每页条数不能小于 1")
    @Max(value = 200, message = "每页条数不能超过 200")
    private long pageSize = 10;
}
