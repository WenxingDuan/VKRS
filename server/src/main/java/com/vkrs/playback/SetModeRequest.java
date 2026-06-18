package com.vkrs.playback;

import jakarta.validation.constraints.NotNull;

public record SetModeRequest(
    @NotNull PlaybackMode mode
) {
}
