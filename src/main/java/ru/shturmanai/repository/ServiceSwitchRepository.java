package ru.shturmanai.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.shturmanai.entity.ServiceSwitch;

public interface ServiceSwitchRepository extends JpaRepository<ServiceSwitch, ServiceSwitch.Service> {
}
