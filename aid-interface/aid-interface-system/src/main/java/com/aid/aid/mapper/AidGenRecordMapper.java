package com.aid.aid.mapper;

import java.util.List;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.aid.aid.domain.AidGenRecord;

/**
 * AI生图/生视频抽卡记录Mapper接口
 *
 * @author 视觉AID
 */
public interface AidGenRecordMapper extends BaseMapper<AidGenRecord>
{
    /**
     * 按统一媒体任务回写生成记录终态（仅命中「处理中」记录，幂等）。
     *
     * @param taskId       统一媒体任务ID
     * @param targetStatus 目标生成状态（1成功 / 2失败）
     * @param fromStatus   源生成状态（0处理中）
     * @param fileUrl      成功产物 URL（失败传 null 不更新）
     * @param errorMessage 失败原因（成功传 null）
     * @return 命中条数
     */
    int finalizeByTaskId(Long taskId, int targetStatus, int fromStatus, String fileUrl, String errorMessage);

    /**
     * 启动补账：join 媒体任务把历史孤儿「处理中」记录按任务终态收口（幂等）。
     *
     * @param taskStatus   媒体任务终态（如 SUCCEEDED）
     * @param targetStatus 目标生成状态
     * @param fromStatus   源生成状态
     * @return 命中条数
     */
    int finalizeByMediaTask(String taskStatus, int targetStatus, int fromStatus);
}
