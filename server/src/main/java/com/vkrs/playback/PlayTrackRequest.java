package com.vkrs.playback;

import jakarta.validation.constraints.NotBlank;

public record PlayTrackRequest(
    @NotBlank String trackId
) {
}
