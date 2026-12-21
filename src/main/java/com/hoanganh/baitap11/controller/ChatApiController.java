package com.hoanganh.baitap11.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.hoanganh.baitap11.dto.SystemStatusDto;
import com.hoanganh.baitap11.model.ChatMessage;
import com.hoanganh.baitap11.model.ChatSession;
import com.hoanganh.baitap11.service.SupportChatService;

@RestController
@RequestMapping("/api/chat")
public class ChatApiController {

	private final SupportChatService service;

	public ChatApiController(SupportChatService service) {
		this.service = service;
	}

	@GetMapping("/status")
	public SystemStatusDto status() {
		return service.getSystemStatus();
	}

	@GetMapping("/sessions")
	public List<ChatSession> sessions() {
		return service.getRecentSessions();
	}

	@GetMapping("/sessions/{roomId}/messages")
	public List<ChatMessage> messages(@PathVariable String roomId) {
		return service.getMessagesByRoomId(roomId);
	}
}
