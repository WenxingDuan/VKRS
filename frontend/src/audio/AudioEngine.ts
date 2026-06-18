import { apiUrl, type StationSnapshot } from "../api/client";

export interface AudioEngineSnapshot {
  locked: boolean;
  loading: boolean;
  error: string | null;
  currentTime: number;
  duration: number;
  paused: boolean;
}

export type AudioSupportLevel = "probably" | "maybe" | "unsupported" | "unknown";

export interface AudioSupportResult {
  level: AudioSupportLevel;
  lossless: boolean;
  label: string;
}

type AudioListener = (snapshot: AudioEngineSnapshot) => void;

const LOSSLESS_MIME_MARKERS = ["flac", "wav", "wave", "aiff", "aif", "alac", "x-ape"];

const SUPPORT_MIME_ALIASES: Record<string, readonly string[]> = {
  "audio/aiff": ["audio/aif", "audio/x-aiff"],
  "audio/alac": ['audio/mp4; codecs="alac"', "audio/mp4"],
  "audio/opus": ['audio/ogg; codecs="opus"', 'audio/webm; codecs="opus"'],
  "audio/x-ape": ["audio/ape"],
  "audio/x-matroska": ["audio/matroska", "audio/webm"],
  "audio/x-ms-wma": ["audio/wma"]
};

export class AudioEngine {
  private readonly audio: HTMLAudioElement;
  private readonly listeners = new Set<AudioListener>();
  private sourceUrl: string | null = null;
  private locked = false;
  private loading = false;
  private error: string | null = null;
  private playbackRateReset: number | null = null;

  constructor() {
    this.audio = new Audio();
    this.audio.preload = "auto";

    this.audio.addEventListener("loadstart", () => {
      this.loading = true;
      this.emit();
    });
    this.audio.addEventListener("canplay", () => {
      this.loading = false;
      this.emit();
    });
    this.audio.addEventListener("timeupdate", () => this.emit());
    this.audio.addEventListener("durationchange", () => this.emit());
    this.audio.addEventListener("play", () => {
      this.locked = false;
      this.emit();
    });
    this.audio.addEventListener("pause", () => this.emit());
    this.audio.addEventListener("error", () => {
      this.loading = false;
      this.error = "当前音频无法播放";
      this.emit();
    });
  }

  subscribe(listener: AudioListener): () => void {
    this.listeners.add(listener);
    listener(this.snapshot());
    return () => this.listeners.delete(listener);
  }

  sync(snapshot: StationSnapshot | null): void {
    if (!snapshot?.track) {
      this.pause();
      return;
    }

    const sourceUrl = apiUrl(snapshot.track.streamUrl);
    const changedTrack = sourceUrl !== this.sourceUrl;
    if (changedTrack) {
      this.sourceUrl = sourceUrl;
      this.error = null;
      this.loading = true;
      this.audio.src = sourceUrl;
      this.audio.load();
    }

    const desiredPosition = desiredPositionSeconds(snapshot);
    if (changedTrack || Math.abs(this.audio.currentTime - desiredPosition) > 1.5) {
      this.seek(desiredPosition);
    } else {
      this.smoothSmallDrift(desiredPosition - this.audio.currentTime);
    }

    if (snapshot.playing) {
      void this.play();
    } else {
      this.pause();
    }
  }

  async unlock(): Promise<void> {
    this.locked = false;
    await this.play();
  }

  seek(positionSeconds: number): void {
    if (!Number.isFinite(positionSeconds)) {
      return;
    }
    this.audio.currentTime = Math.max(0, positionSeconds);
    this.emit();
  }

  pause(): void {
    this.audio.pause();
    this.resetPlaybackRate();
  }

  private async play(): Promise<void> {
    try {
      await this.audio.play();
      this.locked = false;
      this.error = null;
    } catch (error) {
      this.locked = true;
      this.error = playbackErrorMessage(error);
    } finally {
      this.emit();
    }
  }

  private smoothSmallDrift(driftSeconds: number): void {
    if (Math.abs(driftSeconds) < 0.3) {
      this.resetPlaybackRate();
      return;
    }
    this.audio.playbackRate = driftSeconds > 0 ? 1.03 : 0.97;
    if (this.playbackRateReset !== null) {
      window.clearTimeout(this.playbackRateReset);
    }
    this.playbackRateReset = window.setTimeout(() => this.resetPlaybackRate(), 1200);
  }

  private resetPlaybackRate(): void {
    this.audio.playbackRate = 1;
    if (this.playbackRateReset !== null) {
      window.clearTimeout(this.playbackRateReset);
      this.playbackRateReset = null;
    }
  }

  private snapshot(): AudioEngineSnapshot {
    return {
      locked: this.locked,
      loading: this.loading,
      error: this.error,
      currentTime: Number.isFinite(this.audio.currentTime) ? this.audio.currentTime : 0,
      duration: Number.isFinite(this.audio.duration) ? this.audio.duration : 0,
      paused: this.audio.paused
    };
  }

  private emit(): void {
    const snapshot = this.snapshot();
    for (const listener of this.listeners) {
      listener(snapshot);
    }
  }
}

function desiredPositionSeconds(snapshot: StationSnapshot): number {
  if (!snapshot.playing) {
    return snapshot.currentPositionSeconds;
  }
  const elapsedSinceSnapshot = Math.max(0, Date.now() - snapshot.serverTimeEpochMillis) / 1000;
  const desired = snapshot.currentPositionSeconds + elapsedSinceSnapshot;
  const duration = snapshot.track?.durationSeconds ?? 0;
  return duration > 0 ? Math.min(desired, duration) : desired;
}

function playbackErrorMessage(error: unknown): string {
  if (error instanceof DOMException && error.name === "NotAllowedError") {
    return "浏览器等待音频授权";
  }
  return "当前音频无法播放";
}

export function detectAudioSupport(mimeType: string | null | undefined): AudioSupportResult {
  if (!mimeType) {
    return { level: "unknown", lossless: false, label: "未知格式" };
  }

  const normalized = mimeType.toLowerCase();
  const lossless = LOSSLESS_MIME_MARKERS.some((marker) => normalized.includes(marker));
  const audio = new Audio();
  const level = supportLevelForMime(audio, normalized);

  if (level === "probably") {
    return { level, lossless, label: lossless ? "无损可播放" : "可播放" };
  }
  if (level === "maybe") {
    return { level, lossless, label: lossless ? "无损可能可播放" : "可能可播放" };
  }
  return { level, lossless, label: lossless ? "当前浏览器可能不支持此无损格式" : "当前浏览器可能不支持此格式" };
}

function supportLevelForMime(audio: HTMLAudioElement, normalizedMimeType: string): AudioSupportLevel {
  const candidates = [normalizedMimeType, ...(SUPPORT_MIME_ALIASES[normalizedMimeType] ?? [])];
  let sawMaybe = false;

  for (const candidate of candidates) {
    const support = audio.canPlayType(candidate);
    if (support === "probably") {
      return "probably";
    }
    if (support === "maybe") {
      sawMaybe = true;
    }
  }

  return sawMaybe ? "maybe" : "unsupported";
}
