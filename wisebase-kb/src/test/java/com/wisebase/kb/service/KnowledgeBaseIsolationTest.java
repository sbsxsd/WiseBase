package com.wisebase.kb.service;

import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.kb.entity.KnowledgeBase;
import com.wisebase.kb.enums.KbType;
import com.wisebase.kb.mapper.KbChunkMapper;
import com.wisebase.kb.mapper.KbDocumentMapper;
import com.wisebase.kb.mapper.KnowledgeBaseMapper;
import com.wisebase.kb.service.impl.KnowledgeBaseServiceImpl;
import com.wisebase.kb.storage.MinioStorageService;
import com.wisebase.kb.vector.VectorCleaner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * W8 收尾 P0-3：知识库越权回归（双账号视角）。
 *
 * <p>隔离矩阵（alice=创建者，bob=同租户他人，carol=跨租户用户）：
 * <ul>
 *   <li>跨租户：读写改删一律 KB_NOT_FOUND（不泄露存在性）</li>
 *   <li>PRIVATE：仅创建者可读可管，同租户他人也按不存在处理</li>
 *   <li>TENANT：同租户他人可读（detail/检索），但改删仅创建者/ADMIN</li>
 *   <li>内部链路（MQ/检索）：显式传 tenantId/userId，同样拒绝跨租户与 PRIVATE 他人</li>
 * </ul>
 */
class KnowledgeBaseIsolationTest {

    private static final Long KB_ID = 5L;
    private static final Long TENANT_A = 1L;
    private static final Long TENANT_B = 2L;
    private static final Long ALICE = 100L;
    private static final Long BOB = 200L;

    private KnowledgeBaseMapper kbMapper;
    private KnowledgeBaseServiceImpl kbService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        kbMapper = Mockito.mock(KnowledgeBaseMapper.class);
        TransactionTemplate transactionTemplate = Mockito.mock(TransactionTemplate.class);
        // 让 delete 的级联短事务直接执行回调（Mockito 默认不执行 lambda 参数）
        doAnswer(inv -> {
            ((Consumer<?>) inv.getArgument(0)).accept(null);
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());

        kbService = new KnowledgeBaseServiceImpl(
                kbMapper,
                Mockito.mock(KbDocumentMapper.class),
                Mockito.mock(KbChunkMapper.class),
                Mockito.mock(VectorCleaner.class),
                Mockito.mock(MinioStorageService.class),
                transactionTemplate);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    private void login(Long userId, Long tenantId, String role) {
        UserContext.set(new UserContext.LoginUser(userId, tenantId, "u" + userId, role));
    }

    private KnowledgeBase kb(Long tenantId, Long ownerId, String visibility, KbType type) {
        KnowledgeBase entity = new KnowledgeBase();
        entity.setId(KB_ID);
        entity.setTenantId(tenantId);
        entity.setOwnerId(ownerId);
        entity.setVisibility(visibility);
        entity.setKbType(type);
        entity.setName("kb-" + KB_ID);
        return entity;
    }

    @Test
    void crossTenantAccessRejectedAsNotFound() {
        // carol（租户2）访问租户1的库：读写改删一律"不存在"，不泄露数据存在性
        when(kbMapper.selectById(KB_ID)).thenReturn(kb(TENANT_A, ALICE, "PRIVATE", KbType.USER));
        login(300L, TENANT_B, "USER");

        BusinessException e = assertThrows(BusinessException.class, () -> kbService.detail(KB_ID));
        assertEquals(ErrorCode.KB_NOT_FOUND.getCode(), e.getCode());
        assertEquals(ErrorCode.KB_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> kbService.update(KB_ID,
                        new com.wisebase.kb.dto.KnowledgeBaseUpdateRequest())).getCode());
        assertEquals(ErrorCode.KB_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> kbService.delete(KB_ID)).getCode());
    }

    @Test
    void othersPrivateKbHiddenFromSameTenantUser() {
        // bob 与 alice 同租户：PRIVATE 库对 bob 按不存在处理（读、改都不行）
        when(kbMapper.selectById(KB_ID)).thenReturn(kb(TENANT_A, ALICE, "PRIVATE", KbType.USER));
        login(BOB, TENANT_A, "USER");

        assertEquals(ErrorCode.KB_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> kbService.detail(KB_ID)).getCode());
        assertEquals(ErrorCode.KB_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> kbService.update(KB_ID,
                        new com.wisebase.kb.dto.KnowledgeBaseUpdateRequest())).getCode());
    }

    @Test
    void ownerCanReadAndManageOwnKb() {
        when(kbMapper.selectById(KB_ID)).thenReturn(kb(TENANT_A, ALICE, "PRIVATE", KbType.USER));
        login(ALICE, TENANT_A, "USER");

        assertDoesNotThrow(() -> kbService.detail(KB_ID));
        assertDoesNotThrow(() -> kbService.requireManageable(KB_ID));
    }

    @Test
    void tenantSharedKbReadableButReadOnlyForOthers() {
        // TENANT 共享库：bob 可读（详情/检索链路放行），但改删按不存在拒绝
        when(kbMapper.selectById(KB_ID)).thenReturn(kb(TENANT_A, ALICE, "TENANT", KbType.USER));

        login(BOB, TENANT_A, "USER");
        assertDoesNotThrow(() -> kbService.detail(KB_ID));
        assertDoesNotThrow(() -> kbService.requireReadable(KB_ID));
        assertEquals(ErrorCode.KB_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> kbService.delete(KB_ID)).getCode());
    }

    @Test
    void adminCanManageOthersTenantKb() {
        // ADMIN 可管理租户内他人知识库（级联删除走完整链路）
        when(kbMapper.selectById(KB_ID)).thenReturn(kb(TENANT_A, ALICE, "TENANT", KbType.USER));
        when(kbMapper.selectList(any())).thenReturn(List.of());
        login(999L, TENANT_A, "ADMIN");

        assertDoesNotThrow(() -> kbService.delete(KB_ID));
        verify(kbMapper).deleteById(KB_ID);
    }

    @Test
    void internalPathRejectsCrossTenantAndOthersPrivate() {
        // 内部链路（MQ/检索问答）显式传身份：跨租户、租户内他人 PRIVATE 都拒绝
        when(kbMapper.selectById(KB_ID)).thenReturn(kb(TENANT_A, ALICE, "PRIVATE", KbType.USER));

        assertEquals(ErrorCode.KB_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class,
                        () -> kbService.requireReadableForUser(KB_ID, TENANT_B, BOB)).getCode());
        assertEquals(ErrorCode.KB_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class,
                        () -> kbService.requireReadableForUser(KB_ID, TENANT_A, BOB)).getCode());
    }

    @Test
    void internalPathAllowsOwnerAndResearchKb() {
        // owner 本人放行；RESEARCH 研究素材库仅内部链路可达
        KnowledgeBase research = kb(TENANT_A, ALICE, "PRIVATE", KbType.RESEARCH);
        when(kbMapper.selectById(KB_ID)).thenReturn(research);

        assertSame(research, kbService.requireReadableForUser(KB_ID, TENANT_A, BOB));
    }
}
