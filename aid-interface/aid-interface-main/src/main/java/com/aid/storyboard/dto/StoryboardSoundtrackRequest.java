package com.aid.storyboard.dto;

import com.aid.media.dto.OfficialAudioGenerateRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

public record StoryboardSoundtrackRequest(@NotNull Long projectId, Long episodeId,
                                          @NotNull Long storyboardId, @NotNull Long sourceRecordId,
                                          @NotNull @Valid OfficialAudioGenerateRequest request) { }
