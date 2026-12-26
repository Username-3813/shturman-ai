package ru.shturmanai.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.export.PdfExportRenderer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Service
public class AccountErasureFileCleanup {
    private static final Logger log=LoggerFactory.getLogger(AccountErasureFileCleanup.class);
    private final JdbcTemplate jdbc;
    private final Path directory;

    public AccountErasureFileCleanup(JdbcTemplate jdbc,PdfExportRenderer renderer) {
        this.jdbc=jdbc;
        this.directory=renderer.getExportDir();
    }

    private record FileId(long trip,long export) {}

    @Scheduled(initialDelayString="${app.account-erasure.cleanup-initial-delay-ms:10000}",fixedDelay=60000)
    @Transactional
    public void cleanup() {
        var pending=jdbc.query("""
                SELECT trip_id,export_id FROM account_erasure_files
                ORDER BY trip_id,export_id LIMIT 100 FOR UPDATE SKIP LOCKED
                """,(rs,row)->new FileId(rs.getLong(1),rs.getLong(2)));
        for (var file:pending) {
            try {
                // Use exactly the renderer's deterministic basename. Never trust a stored arbitrary path.
                Files.deleteIfExists(directory.resolve("export_"+file.trip()+"_"+file.export()+".pdf"));
                jdbc.update("DELETE FROM account_erasure_files WHERE trip_id=? AND export_id=?",file.trip(),file.export());
            } catch (IOException|SecurityException ex) {
                log.warn("Не удалось удалить PDF после удаления аккаунта: {}",ex.getClass().getSimpleName());
            }
        }
    }
}
