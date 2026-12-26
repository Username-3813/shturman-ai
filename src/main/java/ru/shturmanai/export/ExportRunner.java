package ru.shturmanai.export;

import ru.shturmanai.service.ExportStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Optional;

@Component
public class ExportRunner {

    private static final Logger log = LoggerFactory.getLogger(ExportRunner.class);

    private final ExportStore exportStore;
    private final PdfExportRenderer renderer;

    public ExportRunner(ExportStore exportStore, PdfExportRenderer renderer) {
        this.exportStore = exportStore;
        this.renderer = renderer;
    }

    @Async("exportTaskExecutor")
    public void run(Long exportId) {
        try {
            Optional<PdfExportData> data = exportStore.loadData(exportId);
            if (data.isEmpty()) {
                return;
            }
            Path file = renderer.render(data.get());
            exportStore.markReady(exportId, file.toString());
            log.info("Экспорт {} готов: {}", exportId, file);
        } catch (Exception e) {
            log.error("Экспорт {} завершился ошибкой: {}", exportId, e.getClass().getSimpleName());
            exportStore.markFailed(exportId);
        }
    }
}