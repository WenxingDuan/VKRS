package com.vkrs.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vkrs.config.VkrsProperties;
import org.junit.jupiter.api.Test;

class AudioMetadataReaderTests {

    @Test
    void parsesTagAliasesAndEmbeddedCoverFlag() throws Exception {
        AudioMetadataReader reader = new AudioMetadataReader(new VkrsProperties(), new ObjectMapper());

        AudioMetadata metadata = reader.parseProbeOutput("""
            {
              "streams": [
                {
                  "index": 1,
                  "codec_type": "video",
                  "disposition": {
                    "attached_pic": 1
                  }
                }
              ],
              "format": {
                "duration": "123.45",
                "tags": {
                  "TITLE": "Tagged Song",
                  "Artist": "Track Artist",
                  "ALBUM": "Tagged Album",
                  "Album Artist": "Tagged Album Artist",
                  "TRACKNUMBER": "07/12",
                  "DISCNUMBER": "2/3"
                }
              }
            }
            """);

        assertThat(metadata.title()).isEqualTo("Tagged Song");
        assertThat(metadata.artist()).isEqualTo("Track Artist");
        assertThat(metadata.albumTitle()).isEqualTo("Tagged Album");
        assertThat(metadata.albumArtist()).isEqualTo("Tagged Album Artist");
        assertThat(metadata.trackNumber()).isEqualTo(7);
        assertThat(metadata.discNumber()).isEqualTo(2);
        assertThat(metadata.durationSeconds()).isEqualTo(123.45);
        assertThat(metadata.embeddedCover()).isTrue();
    }
}
