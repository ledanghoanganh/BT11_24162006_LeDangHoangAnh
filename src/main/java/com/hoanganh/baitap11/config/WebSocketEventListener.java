package com.hoanganh.baitap11.config;

import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import com.hoanganh.baitap11.service.SupportChatService;

@Component
public class WebSocketEventListener {

	private final SupportChatService supportChatService;

	public WebSocketEventListener(SupportChatService supportChatService) {
		this.supportChatService = supportChatService;
	}

	@EventListener
	public void handleWebSocketDisconnectListener(SessionDisconnectEvent event) {
		String sessionId = StompHeaderAccessor.wrap(event.getMessage()).getSessionId();
		supportChatService.handleSessionDisconnect(sessionId);
	}
}
