package ru.shturmanai.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.shturmanai.entity.AppSettingHistory;

import java.util.List;

public interface AppSettingHistoryRepository extends JpaRepository<AppSettingHistory, Long> {

    List<AppSettingHistory> findByKeyOrderByChangedAtDesc(String key);

    List<AppSettingHistory> findFirst50ByKeyOrderByChangedAtDesc(String key);

    List<AppSettingHistory> findFirst50ByKeyOrderByVersionDescIdDesc(String key);

    List<AppSettingHistory> findByKeyAndVersion(String key,long version);
}
