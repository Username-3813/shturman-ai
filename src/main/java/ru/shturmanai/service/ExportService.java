package ru.shturmanai.service;

import ru.shturmanai.entity.ExportFile;
import ru.shturmanai.exception.BusinessRuleException;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.export.ExportRunner;
import ru.shturmanai.export.PdfExportRenderer;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;

@Service
public class ExportService {

    public record DownloadFile(Path path, String fileName) {
    }

    private final TripService tripService;
    private final ExportStore exportStore;
    private final ExportRunner exportRunner;
    private final PdfExportRenderer renderer;

    public ExportService(TripService tripService,
                         ExportStore exportStore,
                         ExportRunner exportRunner,
                         PdfExportRenderer renderer) {
        this.tripService = tripService;
        this.exportStore = exportStore;
        this.exportRunner = exportRunner;
        this.renderer = renderer;
    }

    public ExportFile startPdf(Long userId, Long tripId) {
        tripService.getOwned(userId, tripId);
        ExportFile file = exportStore.createPending(userId, tripId);
        try {
            exportRunner.run(file.getId());
        } catch (TaskRejectedException e) {
            exportStore.markFailed(file.getId());
            throw new ExternalServiceException("Сервис экспорта перегружен. Повтори позже");
        }
        return file;
    }

    public ExportFile get(Long userId, Long exportId) {
        return exportStore.getOwned(userId, exportId);
    }

    public DownloadFile download(Long userId, Long exportId) {
        ExportFile file = exportStore.getOwned(userId, exportId);
        switch (file.getStatus()) {
            case PENDING -> throw new ConflictException("Файл еще формируется. Повтори запрос через несколько секунд");
            case FAILED -> throw new BusinessRuleException("Не удалось сформировать файл. Запусти экспорт заново");
            default -> {
            }
        }

        Path path = Path.of(file.getFilePath()).toAbsolutePath().normalize();
        if (!path.startsWith(renderer.getExportDir()) || !Files.isRegularFile(path)) {
            throw new NotFoundException("Файл экспорта не найден");
        }
        return new DownloadFile(path, path.getFileName().toString());
    }
}