package edu.campusai.web;

import java.sql.SQLException;
import javax.sql.DataSource;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ReadinessController {
    private final DataSource dataSource;

    public ReadinessController(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @GetMapping("/readyz")
    public ResponseEntity<Void> readiness() {
        return ResponseEntity.status(databaseReady() ? 200 : 503)
                .cacheControl(CacheControl.noStore())
                .build();
    }

    private boolean databaseReady() {
        try (var connection = dataSource.getConnection()) {
            return connection.isValid(1);
        } catch (SQLException exception) {
            return false;
        }
    }
}
