import { useEffect, useMemo, useState } from "react";
import { AudioEngine, type AudioEngineSnapshot } from "../audio/AudioEngine";
import type { StationSnapshot } from "../api/client";

const INITIAL_AUDIO_STATE: AudioEngineSnapshot = {
  locked: false,
  loading: false,
  error: null,
  currentTime: 0,
  duration: 0,
  paused: true
};

export function useAudioSync(snapshot: StationSnapshot | null | undefined) {
  const engine = useMemo(() => new AudioEngine(), []);
  const [audioState, setAudioState] = useState<AudioEngineSnapshot>(INITIAL_AUDIO_STATE);

  useEffect(() => engine.subscribe(setAudioState), [engine]);

  useEffect(() => {
    engine.sync(snapshot ?? null);
  }, [engine, snapshot]);

  useEffect(() => {
    const refreshOnVisible = () => {
      if (document.visibilityState === "visible") {
        engine.sync(snapshot ?? null);
      }
    };
    document.addEventListener("visibilitychange", refreshOnVisible);
    return () => document.removeEventListener("visibilitychange", refreshOnVisible);
  }, [engine, snapshot]);

  return {
    audioState,
    unlockAudio: () => engine.unlock()
  };
}
