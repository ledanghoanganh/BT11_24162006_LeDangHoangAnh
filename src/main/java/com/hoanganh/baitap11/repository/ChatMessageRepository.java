package com.hoanganh.baitap11.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.hoanganh.baitap11.model.ChatMessage;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

	List<ChatMessage> findByRoomIdOrderBySentAtAscIdAsc(String roomId);
}
