import { apiUrl, type StationListenerCount, type StationSnapshot } from "../api/client";

export type StationConnectionState = "connecting" | "connected" | "disconnected";

export interface StationEventSubscription {
  close: () => void;
}

export function subscribeToStation(
  stationId: string,
  onSnapshot: (snapshot: StationSnapshot) => void,
  onListenerCount: (listenerCount: number) => void,
  onConnectionState: (state: StationConnectionState) => void,
  onError: (error: Event) => void
): StationEventSubscription {
  onConnectionState("connecting");
  const source = new EventSource(apiUrl(`/api/stations/${stationId}/events`));

  const handleSnapshot = (event: MessageEvent<string>) => {
    onConnectionState("connected");
    const snapshot = JSON.parse(event.data) as StationSnapshot;
    onListenerCount(snapshot.listenerCount);
    onSnapshot(snapshot);
  };

  const handleListeners = (event: MessageEvent<string>) => {
    const count = JSON.parse(event.data) as StationListenerCount;
    onListenerCount(count.listenerCount);
  };

  source.addEventListener("snapshot", handleSnapshot);
  source.addEventListener("listeners", handleListeners);
  source.onopen = () => onConnectionState("connected");
  source.onerror = (event) => {
    onConnectionState("disconnected");
    onError(event);
  };

  return {
    close: () => source.close()
  };
}
