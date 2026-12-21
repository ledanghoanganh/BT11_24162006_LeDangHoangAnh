package com.hoanganh.baitap11.controller;

import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.stereotype.Controller;

import com.hoanganh.baitap11.dto.CancelRequest;
import com.hoanganh.baitap11.dto.ChatMessageRequest;
import com.hoanganh.baitap11.dto.CustomerSupportRequest;
import com.hoanganh.baitap11.dto.EndChatRequest;
import com.hoanganh.baitap11.dto.StaffDecisionRequest;
import com.hoanganh.baitap11.dto.StaffOnlineRequest;
import com.hoanganh.baitap11.service.SupportChatService;

@Controller
public class SupportWebSocketController {

	private final SupportChatService service;

	public SupportWebSocketController(SupportChatService service) {
		this.service = service;
	}

	@MessageMapping("/staff/online")
	public void staffOnline(StaffOnlineRequest req, SimpMessageHeaderAccessor headers) {
		service.registerStaffOnline(req.getStaffId(), req.getStaffName(), headers.getSessionId());
	}

	@MessageMapping("/staff/offline")
	public void staffOffline(StaffOnlineRequest req) {
		service.setStaffOffline(req.getStaffId());
	}

	@MessageMapping("/staff/accept")
	public void staffAccept(StaffDecisionRequest req) {
		service.acceptSupportRequest(req.getStaffId(), req.getRoomId());
	}

	@MessageMapping("/staff/decline")
	public void staffDecline(StaffDecisionRequest req) {
		service.declineSupportRequest(req.getStaffId(), req.getRoomId());
	}

	@MessageMapping("/customer/request")
	public void customerRequest(CustomerSupportRequest req, SimpMessageHeaderAccessor headers) {
		service.requestSupport(req.getCustomerId(), req.getCustomerName(), headers.getSessionId());
	}

	@MessageMapping("/customer/cancel")
	public void customerCancel(CancelRequest req) {
		service.cancelWaitingRequest(req.getCustomerId());
	}

	@MessageMapping("/chat.send")
	public void sendMessage(ChatMessageRequest req) {
		service.sendMessage(req);
	}

	@MessageMapping("/chat.end")
	public void endChat(EndChatRequest req) {
		service.endChat(req.getRoomId(), req.getSenderName(), req.getSenderRole());
	}
}
