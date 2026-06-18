package com.vkrs.playback;

import jakarta.validation.constraints.PositiveOrZero;

public record SeekRequest(
    @PositiveOrZero double positionSeconds
) {
}
