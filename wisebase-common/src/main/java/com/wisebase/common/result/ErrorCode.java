package com.wisebase.common.result;

import lombok.Getter;

/**
 * 全局错误码
 *
 * <p>分段约定：
 * <ul>
 *     <li>A0xxx：通用/系统级</li>
 *     <li>B1xxx：用户/租户/鉴权</li>
 *     <li>C1xxx：知识库/文档</li>
 *     <li>C2xxx：解析/切片/向量化/检索</li>
 *     <li>D1xxx：模型调用/对话</li>
 * </ul>
 */
@Getter
public enum ErrorCode {

    /* ========== 通用 A0xxx ========== */
    SUCCESS(200, "操作成功"),
    PARAM_ERROR(400, "请求参数错误"),
    UNAUTHORIZED(401, "未登录或登录已过期"),
    FORBIDDEN(403, "无权访问该资源"),
    NOT_FOUND(404, "请求的资源不存在"),
    METHOD_NOT_ALLOWED(405, "请求方法不支持"),
    REQUEST_TOO_LARGE(413, "上传文件过大"),
    SYSTEM_ERROR(500, "系统繁忙，请稍后重试"),
    SERVICE_UNAVAILABLE(503, "服务暂时不可用"),

    /* ========== 用户/租户/鉴权 B1xxx ========== */
    USERNAME_OR_PASSWORD_ERROR(1001, "用户名或密码错误"),
    USERNAME_EXISTS(1002, "用户名已存在"),
    USER_DISABLED(1003, "账号已被禁用"),
    TOKEN_INVALID(1004, "登录凭证无效"),
    TOKEN_EXPIRED(1005, "登录凭证已过期"),
    TENANT_NOT_FOUND(1010, "租户不存在或已停用"),
    TENANT_QUOTA_EXCEEDED(1011, "租户配额已用尽"),
    STORAGE_QUOTA_EXCEEDED(1012, "存储配额不足"),
    TOKEN_QUOTA_EXCEEDED(1013, "本月 Token 配额已用尽"),
    TENANT_JOIN_FORBIDDEN(1014, "该租户已存在，无法直接注册加入，请联系管理员邀请"),

    /* ========== 知识库/文档 C1xxx ========== */
    KB_NOT_FOUND(1101, "知识库不存在"),
    KB_NAME_EXISTS(1102, "知识库名称已存在"),
    DOC_NOT_FOUND(1111, "文档不存在"),
    DOC_TYPE_UNSUPPORTED(1112, "不支持的文档类型"),
    DOC_STATUS_ILLEGAL(1113, "当前文档状态不允许该操作"),
    FILE_STORAGE_ERROR(1121, "文件存储操作异常"),

    /* ========== 解析/切片/向量化/检索 C2xxx ========== */
    DOC_PARSE_FAILED(1201, "文档解析失败"),
    DOC_SLICE_FAILED(1202, "文档切片失败"),
    EMBEDDING_FAILED(1203, "文本向量化失败"),
    VECTOR_STORE_ERROR(1204, "向量库操作异常"),
    SEARCH_FAILED(1211, "检索失败"),

    /* ========== 模型调用/对话 D1xxx ========== */
    SESSION_NOT_FOUND(1301, "会话不存在"),
    LLM_CALL_FAILED(1311, "大模型调用失败"),
    ALL_MODEL_UNAVAILABLE(1312, "所有模型均不可用，请稍后重试"),
    RATE_LIMIT_EXCEEDED(1321, "请求过于频繁，请稍后重试"),

    /* ========== 教学知识库 14xx ========== */
    TEACH_GOAL_NOT_FOUND(1401, "学习目标不存在"),
    TEACH_GOAL_STATUS_ILLEGAL(1402, "学习目标状态不允许该操作"),
    TEACH_GOAL_NOT_READY(1403, "学习目标信息未齐备，请继续澄清"),
    TEACH_PLAN_NOT_FOUND(1411, "学习路线不存在"),
    TEACH_PLAN_STATUS_ILLEGAL(1412, "学习路线状态不允许该操作"),
    TEACH_LESSON_NOT_FOUND(1421, "讲解文档不存在"),
    TEACH_LESSON_STATUS_ILLEGAL(1422, "讲解文档状态不允许该操作"),
    TEACH_SECTION_NOT_FOUND(1423, "讲解章节不存在"),
    TEACH_JOB_NOT_FOUND(1431, "生成任务不存在"),
    TEACH_JOB_STATUS_ILLEGAL(1432, "生成任务状态不允许该操作"),
    TEACH_SOURCE_FETCH_FAILED(1441, "权威来源抓取失败"),
    TEACH_SOURCE_INSUFFICIENT(1442, "权威来源不足，仅能基于用户资料生成"),
    TEACH_SOURCE_DOMAIN_FORBIDDEN(1443, "来源域名不被允许"),
    TEACH_MODEL_OUTPUT_INVALID(1444, "模型结构化输出非法"),
    TEACH_BUDGET_EXCEEDED(1451, "生成预算已用尽"),
    TEACH_RENDER_FAILED(1452, "文档渲染失败"),
    TEACH_JOB_CONCURRENCY_EXCEEDED(1453, "并发生成任务超限"),
    TEACH_REGENERATE_ILLEGAL(1454, "文档当前状态不允许重生成");

    /** 错误码 */
    private final int code;

    /** 默认提示信息 */
    private final String message;

    ErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
