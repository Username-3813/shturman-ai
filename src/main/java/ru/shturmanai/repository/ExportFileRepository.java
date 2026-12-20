package ru.shturmanai.repository;

import ru.shturmanai.entity.ExportFile;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExportFileRepository extends JpaRepository<ExportFile, Long> {
}