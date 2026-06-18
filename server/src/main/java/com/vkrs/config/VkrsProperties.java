package com.vkrs.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "vkrs")
public class VkrsProperties {

    private Path dataDir = Path.of("data");

    @Valid
    private Library library = new Library();

    @Valid
    private Station station = new Station();

    @Valid
    private Media media = new Media();

    @Valid
    private Security security = new Security();

    public Path getDataDir() {
        return dataDir;
    }

    public void setDataDir(Path dataDir) {
        this.dataDir = dataDir;
    }

    public Library getLibrary() {
        return library;
    }

    public void setLibrary(Library library) {
        this.library = library;
    }

    public Station getStation() {
        return station;
    }

    public void setStation(Station station) {
        this.station = station;
    }

    public Media getMedia() {
        return media;
    }

    public void setMedia(Media media) {
        this.media = media;
    }

    public Security getSecurity() {
        return security;
    }

    public void setSecurity(Security security) {
        this.security = security;
    }

    public Path databasePath() {
        return dataDir.resolve("vkrs.db");
    }

    public Path coverCacheDir() {
        return dataDir.resolve("covers");
    }

    public static class Library {
        private Path root = Path.of("MusicLib");

        public Path getRoot() {
            return root;
        }

        public void setRoot(Path root) {
            this.root = root;
        }
    }

    public static class Station {
        @NotBlank
        private String defaultId = "main";

        public String getDefaultId() {
            return defaultId;
        }

        public void setDefaultId(String defaultId) {
            this.defaultId = defaultId;
        }
    }

    public static class Media {
        @NotEmpty
        private List<String> allowedExtensions = new ArrayList<>(List.of(
            "flac", "wav", "wave", "mp3", "m4a", "aac", "ogg", "oga", "opus", "webm",
            "aif", "aiff", "aifc", "alac", "ape", "mka", "wma"
        ));

        private boolean enableTranscoding = false;
        private String ffprobePath = "ffprobe";
        private String ffmpegPath = "ffmpeg";

        public List<String> getAllowedExtensions() {
            return allowedExtensions;
        }

        public void setAllowedExtensions(List<String> allowedExtensions) {
            this.allowedExtensions = allowedExtensions;
        }

        public boolean isEnableTranscoding() {
            return enableTranscoding;
        }

        public void setEnableTranscoding(boolean enableTranscoding) {
            this.enableTranscoding = enableTranscoding;
        }

        public String getFfprobePath() {
            return ffprobePath;
        }

        public void setFfprobePath(String ffprobePath) {
            this.ffprobePath = ffprobePath;
        }

        public String getFfmpegPath() {
            return ffmpegPath;
        }

        public void setFfmpegPath(String ffmpegPath) {
            this.ffmpegPath = ffmpegPath;
        }
    }

    public static class Security {
        private String controlToken = "";

        public String getControlToken() {
            return controlToken;
        }

        public void setControlToken(String controlToken) {
            this.controlToken = controlToken;
        }
    }
}
