package ru.shturmanai.repository;

import ru.shturmanai.entity.ChatMessage;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    Page<ChatMessage> findByTripId(Long tripId, Pageable pageable);

    List<ChatMessage> findTop10ByTripIdAndIdLessThanOrderByIdDesc(Long tripId, Long id);
}