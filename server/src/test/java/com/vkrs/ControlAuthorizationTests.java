package com.vkrs;

import static org.assertj.core.api.Assertions.assertThat;

import com.vkrs.playback.StationSnapshot;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "vkrs.data-dir=build/auth-test-data",
        "vkrs.library.root=build/auth-test-library",
        "vkrs.security.control-token=test-control-password"
    }
)
class ControlAuthorizationTests {

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void readOnlyStationStatusDoesNotRequireControlToken() {
        ResponseEntity<StationSnapshot> response = restTemplate.getForEntity(
            "/api/stations/main/status",
            StationSnapshot.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void controlCommandRequiresConfiguredToken() {
        ResponseEntity<String> missing = restTemplate.postForEntity("/api/stations/main/play", null, String.class);
        ResponseEntity<String> wrong = restTemplate.exchange(
            "/api/stations/main/play",
            HttpMethod.POST,
            new HttpEntity<>(headersWithToken("wrong-password")),
            String.class
        );
        ResponseEntity<StationSnapshot> correct = restTemplate.exchange(
            "/api/stations/main/play",
            HttpMethod.POST,
            new HttpEntity<>(headersWithToken("test-control-password")),
            StationSnapshot.class
        );

        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(wrong.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(correct.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void catalogRescanRequiresConfiguredToken() {
        ResponseEntity<String> missing = restTemplate.postForEntity("/api/catalog/rescan", null, String.class);
        ResponseEntity<String> correct = restTemplate.exchange(
            "/api/catalog/rescan",
            HttpMethod.POST,
            new HttpEntity<>(headersWithToken("test-control-password")),
            String.class
        );

        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(correct.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private static HttpHeaders headersWithToken(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-VKRS-Control-Token", token);
        return headers;
    }
}
