"""Flask application exposing the REST API and chunk endpoints."""
from __future__ import annotations

from io import BytesIO
from typing import Dict

from flask import (
    Flask,
    abort,
    jsonify,
    request,
    send_file,
    url_for,
)
from flask_cors import CORS

from . import config
from .library import MusicLibrary, TrackInfo
from .player_state import PlayerState
from .radio import RadioBroadcast


def create_app() -> Flask:
    library = MusicLibrary(config.MUSIC_DIR)
    state = PlayerState(library, play_mode=config.DEFAULT_PLAY_MODE)
    radio = RadioBroadcast(library, state)
    radio.start()

    app = Flask(__name__)
    CORS(app)

    def state_payload() -> Dict[str, object]:
        status = state.status(library)
        track = state.get_current_track(library)
        cover_available = False
        if track:
            album = library.get_album(track.album)
            cover_available = bool(album and album.cover_path)
        status["cover_url"] = url_for("get_cover", album_name=track.album) if cover_available else None
        return status

    def require_track(track: TrackInfo | None) -> TrackInfo:
        if not track:
            abort(404, description="track not found")
        return track

    @app.route("/api/status", methods=["GET"])
    def get_status():
        return jsonify(state_payload())

    @app.route("/api/albums", methods=["GET"])
    def list_albums():
        albums = []
        for album in library.all_albums():
            data = {
                "album": album.name,
                "cover_url": url_for("get_cover", album_name=album.name) if album.cover_path else None,
                "tracks": [
                    {
                        "title": track.title,
                        "filename": track.filename,
                        "duration": track.duration,
                    }
                    for track in album.tracks
                ],
            }
            albums.append(data)
        return jsonify(albums)

    @app.route("/api/play", methods=["POST"])
    def play():
        state.play()
        return jsonify(state_payload())

    @app.route("/api/pause", methods=["POST"])
    def pause():
        state.pause(library)
        return jsonify(state_payload())

    @app.route("/api/next", methods=["POST"])
    def next_track():
        state.next_track(library)
        radio.notify_track_changed()
        return jsonify(state_payload())

    @app.route("/api/previous", methods=["POST"])
    def previous_track():
        state.previous_track(library)
        radio.notify_track_changed()
        return jsonify(state_payload())

    @app.route("/api/play_track", methods=["POST"])
    def play_track():
        payload = request.get_json(force=True) or {}
        album = payload.get("album")
        filename = payload.get("filename")
        if not album or not filename:
            abort(400, description="album and filename are required")
        track = library.find_track(album, filename)
        require_track(track)
        state.play_track(track)
        radio.notify_track_changed()
        return jsonify(state_payload())

    @app.route("/api/seek", methods=["POST"])
    def seek():
        payload = request.get_json(force=True) or {}
        if "position" not in payload:
            abort(400, description="position is required")
        try:
            position = float(payload["position"])
        except (TypeError, ValueError):
            abort(400, description="position must be numeric")
        track = state.get_current_track(library)
        require_track(track)
        position = state.seek(position, library)
        radio.request_seek(position)
        return jsonify(state_payload())

    @app.route("/api/set_mode", methods=["POST"])
    def set_mode():
        payload = request.get_json(force=True) or {}
        mode = payload.get("mode")
        if mode not in {"sequential", "random"}:
            abort(400, description="mode must be sequential or random")
        state.set_mode(mode)
        return jsonify(state_payload())

    @app.route("/api/chunks/<path:album_name>/<path:filename>/manifest", methods=["GET"])
    def get_chunk_manifest(album_name: str, filename: str):
        track = library.find_track(album_name, filename)
        require_track(track)
        manifest = radio.chunk_manifest(track)
        manifest["track_duration"] = track.duration
        return jsonify(manifest)

    @app.route("/api/chunks/<path:album_name>/<path:filename>/<int:chunk_index>", methods=["GET"])
    def get_chunk(album_name: str, filename: str, chunk_index: int):
        track = library.find_track(album_name, filename)
        require_track(track)
        chunk = radio.chunk_bytes(track, chunk_index)
        if chunk is None:
            abort(404)
        return send_file(
            BytesIO(chunk),
            mimetype="audio/wav",
            as_attachment=False,
            download_name=f"{track.filename}-chunk-{chunk_index}.wav",
        )

    @app.route("/api/tracks/<path:album_name>/<path:filename>", methods=["GET"])
    def get_full_track(album_name: str, filename: str):
        track = library.find_track(album_name, filename)
        require_track(track)
        return send_file(track.path, mimetype="audio/flac")

    @app.route("/cover/<path:album_name>")
    def get_cover(album_name: str):
        album = library.get_album(album_name)
        if not album or not album.cover_path:
            abort(404)
        return send_file(album.cover_path)

    return app


app = create_app()
