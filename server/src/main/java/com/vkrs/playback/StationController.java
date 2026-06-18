package com.vkrs.playback;

import com.vkrs.security.ControlAuthorizationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/stations/{stationId}")
public class StationController {

    private final StationService stationService;
    private final StationEventService stationEventService;
    private final ControlAuthorizationService authorizationService;

    public StationController(
        StationService stationService,
        StationEventService stationEventService,
        ControlAuthorizationService authorizationService
    ) {
        this.stationService = stationService;
        this.stationEventService = stationEventService;
        this.authorizationService = authorizationService;
    }

    @GetMapping("/status")
    public StationSnapshot status(@PathVariable String stationId) {
        return stationService.status(stationId);
    }

    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable String stationId) {
        return stationEventService.subscribe(stationId, () -> stationService.status(stationId));
    }

    @PostMapping("/play")
    public StationSnapshot play(@PathVariable String stationId, HttpServletRequest request) {
        authorizationService.requireAuthorized(request);
        return stationService.play(stationId);
    }

    @PostMapping("/pause")
    public StationSnapshot pause(@PathVariable String stationId, HttpServletRequest request) {
        authorizationService.requireAuthorized(request);
        return stationService.pause(stationId);
    }

    @PostMapping("/seek")
    public StationSnapshot seek(
        @PathVariable String stationId,
        @Valid @RequestBody SeekRequest seekRequest,
        HttpServletRequest request
    ) {
        authorizationService.requireAuthorized(request);
        return stationService.seek(stationId, seekRequest.positionSeconds());
    }

    @PostMapping("/next")
    public StationSnapshot next(@PathVariable String stationId, HttpServletRequest request) {
        authorizationService.requireAuthorized(request);
        return stationService.next(stationId);
    }

    @PostMapping("/previous")
    public StationSnapshot previous(@PathVariable String stationId, HttpServletRequest request) {
        authorizationService.requireAuthorized(request);
        return stationService.previous(stationId);
    }

    @PostMapping("/play-track")
    public StationSnapshot playTrack(
        @PathVariable String stationId,
        @Valid @RequestBody PlayTrackRequest playTrackRequest,
        HttpServletRequest request
    ) {
        authorizationService.requireAuthorized(request);
        return stationService.playTrack(stationId, playTrackRequest.trackId());
    }

    @PostMapping("/mode")
    public StationSnapshot mode(
        @PathVariable String stationId,
        @Valid @RequestBody SetModeRequest modeRequest,
        HttpServletRequest request
    ) {
        authorizationService.requireAuthorized(request);
        return stationService.setMode(stationId, modeRequest.mode());
    }
}
