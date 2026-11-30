package com.wisebase.teach.service;

import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.teach.config.TeachProperties;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachSource;
import com.wisebase.teach.mapper.TeachLessonCitationMapper;
import com.wisebase.teach.mapper.TeachLessonMapper;
import com.wisebase.teach.mapper.TeachLessonSectionMapper;
import com.wisebase.teach.mapper.TeachSourceMapper;
import com.wisebase.teach.mq.MqPublisher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 快照预签名链接的归属校验回归：跨文档/无快照一律拒绝签发。
 */
class TeachLessonSnapshotUrlTest {

    private final TeachLessonMapper lessonMapper = mock(TeachLessonMapper.class);
    private final TeachLessonSectionMapper sectionMapper = mock(TeachLessonSectionMapper.class);
    private final TeachLessonCitationMapper citationMapper = mock(TeachLessonCitationMapper.class);
    private final TeachSourceMapper sourceMapper = mock(TeachSourceMapper.class);
    private final WebSnapshotService webSnapshotService = mock(WebSnapshotService.class);
    private final MqPublisher mqPublisher = mock(MqPublisher.class);
    private final RenderService renderService = mock(RenderService.class);

    private final TeachLessonService service = new TeachLessonService(lessonMapper, sectionMapper,
            citationMapper, sourceMapper, webSnapshotService, null, null, mqPublisher,
            new TeachProperties(), renderService);

    @BeforeEach
    void login() {
        UserContext.set(new UserContext.LoginUser(3L, 2L, "tester", "USER"));
    }

    @AfterEach
    void logout() {
        UserContext.clear();
    }

    private TeachLesson lesson() {
        TeachLesson lesson = new TeachLesson();
        lesson.setId(1L);
        lesson.setTenantId(2L);
        lesson.setUserId(3L);
        lesson.setVersion(1);
        return lesson;
    }

    @Test
    void issuesPresignedUrlForLinkedSourceWithSnapshot() {
        when(lessonMapper.selectOne(any())).thenReturn(lesson());
        when(citationMapper.selectCount(any())).thenReturn(1L);
        TeachSource source = new TeachSource();
        source.setId(9L);
        source.setSnapshotKey("teach/snapshot/2/abc.html");
        when(sourceMapper.selectById(9L)).thenReturn(source);
        when(webSnapshotService.presignedUrl("teach/snapshot/2/abc.html"))
                .thenReturn("http://localhost:9000/wisebase-teach/teach/snapshot/2/abc.html?sig=x");

        Map<String, Object> result = service.snapshotUrl(1L, 9L);

        assertEquals("http://localhost:9000/wisebase-teach/teach/snapshot/2/abc.html?sig=x",
                result.get("url"));
    }

    @Test
    void rejectsSourceNotReferencedByLesson() {
        when(lessonMapper.selectOne(any())).thenReturn(lesson());
        when(citationMapper.selectCount(any())).thenReturn(0L);

        assertThrows(BusinessException.class, () -> service.snapshotUrl(1L, 9L));
    }

    @Test
    void rejectsSourceWithoutSnapshot() {
        when(lessonMapper.selectOne(any())).thenReturn(lesson());
        when(citationMapper.selectCount(any())).thenReturn(1L);
        TeachSource source = new TeachSource();
        source.setId(9L);
        source.setSnapshotKey(null);
        when(sourceMapper.selectById(9L)).thenReturn(source);

        assertThrows(BusinessException.class, () -> service.snapshotUrl(1L, 9L));
    }
}
