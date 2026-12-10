package com.aid.storyboard.listener;

import java.util.Objects;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.aid.aid.domain.media.AidMediaTask;
import com.aid.aid.mapper.AidGenRecordMapper;
import com.aid.aid.mapper.AidMediaTaskMapper;
import com.aid.media.enums.MediaTaskStatus;
import com.aid.media.event.MediaTaskCompletedEvent;
import com.aid.media.event.MediaTaskOssPersistedEvent;

import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * 工作台单发生成记录（aid_gen_record）终态回写监听器。
 *
 * 背景：开源版对「工作台 /generate/media 单发 + 异步 provider」路径缺少
 * gen_record 终态回写——仅批量出图（storyboard_image_generate）与 COMPOSE
 * 有监听器，单发任务 biz_task_type 为空，导致 record 永远停在「处理中」、
 * file_url 为空，后续 setFinalSelection 校验「生成未完成」直接失败。
 *
 * 本监听器按 task_id 关联补齐：任务 SUCCEEDED → record 置 1 并回填 file_url；
 * FAILED → record 置 2，错误信息写 remark。另在启动时做一次幂等补账，
 * 兜住监听器上线前的历史孤儿记录。
 */
@Slf4j
@Component
public class WorkbenchGenRecordFinalizeListener
{
    /** 生成状态(0处理中, 1成功, 2失败) */
    private static final int GEN_STATUS_PROCESSING = 0;
    private static final int GEN_STATUS_SUCCESS = 1;
    private static final int GEN_STATUS_FAILED = 2;

    @Resource
    private AidMediaTaskMapper aidMediaTaskMapper;

    @Resource
    private AidGenRecordMapper aidGenRecordMapper;

    /** 任务终态事件：SUCCEEDED 即回写（此时 oss_url 已持久化完成）；FAILED 置失败态。 */
    @EventListener
    @Order(230)
    public void onMediaTaskCompleted(MediaTaskCompletedEvent event)
    {
        if (Objects.isNull(event) || Objects.isNull(event.getTaskId())) {
            return;
        }
        AidMediaTask task = aidMediaTaskMapper.selectById(event.getTaskId());
        if (Objects.isNull(task)) {
            return;
        }
        if (MediaTaskStatus.SUCCEEDED.name().equals(task.getStatus())) {
            if (StrUtil.isBlank(task.getOssUrl())) {
                // 理论上 IMAGE/VIDEO 先持久化再进终态；兜底留给后续事件
                log.warn("工作台记录回写: 任务成功但 oss_url 为空, 等待后续持久化事件, mediaTaskId={}", task.getId());
                return;
            }
            finalizeRecords(task, GEN_STATUS_SUCCESS, null);
        }
        else if (MediaTaskStatus.FAILED.name().equals(task.getStatus())) {
            finalizeRecords(task, GEN_STATUS_FAILED, task.getErrorMessage());
        }
    }

    /** OSS 持久化事件：成功收口（兼容持久化晚于终态事件的时序）。 */
    @EventListener
    @Order(230)
    public void onMediaTaskOssPersisted(MediaTaskOssPersistedEvent event)
    {
        if (Objects.isNull(event) || Objects.isNull(event.getTaskId())) {
            return;
        }
        AidMediaTask task = aidMediaTaskMapper.selectById(event.getTaskId());
        if (Objects.isNull(task) || !MediaTaskStatus.SUCCEEDED.name().equals(task.getStatus())
                || StrUtil.isBlank(task.getOssUrl())) {
            return;
        }
        finalizeRecords(task, GEN_STATUS_SUCCESS, null);
    }

    /**
     * 启动补账：把「处理中 record + 已成功 task(oss_url 就绪)」的历史孤儿一次性收口，
     * 条件幂等，重复执行无副作用。
     */
    @EventListener(ApplicationReadyEvent.class)
    @Order(230)
    public void backfillOnStartup()
    {
        try {
            int n = aidGenRecordMapper.finalizeByMediaTask("SUCCEEDED", GEN_STATUS_SUCCESS, GEN_STATUS_PROCESSING);
            if (n > 0) {
                log.info("工作台生成记录启动补账: 成功收口 {} 条", n);
            }
        } catch (Exception e) {
            log.error("工作台生成记录启动补账失败", e);
        }
    }

    private void finalizeRecords(AidMediaTask task, int targetStatus, String errorMessage)
    {
        try {
            int n = aidGenRecordMapper.finalizeByTaskId(task.getId(), targetStatus,
                    GEN_STATUS_PROCESSING, task.getOssUrl(), errorMessage);
            if (n > 0) {
                log.info("工作台生成记录终态回写: mediaTaskId={}, status={}, 命中 {} 条", task.getId(), targetStatus, n);
            }
        } catch (Exception e) {
            log.error("工作台生成记录终态回写失败, mediaTaskId={}", task.getId(), e);
        }
    }
}
