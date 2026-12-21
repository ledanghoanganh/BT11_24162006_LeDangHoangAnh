package com.hoanganh.baitap11.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.hoanganh.baitap11.model.ChatSession;

public interface ChatSessionRepository extends JpaRepository<ChatSession, Long> {

	Optional<ChatSession> findByRoomId(String roomId);

	List<ChatSession> findTop20ByOrderByCreatedAtDesc();
}
