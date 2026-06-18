package com.vkrs.catalog;

import com.vkrs.security.ControlAuthorizationService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/catalog")
public class CatalogController {

    private final CatalogRepository repository;
    private final CatalogScanner scanner;
    private final ControlAuthorizationService authorizationService;

    public CatalogController(
        CatalogRepository repository,
        CatalogScanner scanner,
        ControlAuthorizationService authorizationService
    ) {
        this.repository = repository;
        this.scanner = scanner;
        this.authorizationService = authorizationService;
    }

    @GetMapping("/albums")
    public List<AlbumResponse> albums() {
        return repository.listAlbums();
    }

    @GetMapping("/albums/{albumId}")
    public ResponseEntity<AlbumResponse> album(@PathVariable String albumId) {
        return repository.findAlbum(albumId)
            .map(ResponseEntity::ok)
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/rescan")
    public CatalogScanResult rescan(HttpServletRequest request) {
        authorizationService.requireAuthorized(request);
        return scanner.scan();
    }

    @GetMapping("/scan-status")
    public CatalogScanStatus scanStatus() {
        return scanner.status();
    }
}
