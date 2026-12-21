package com.hoanganh.baitap11.dto;

import com.hoanganh.baitap11.model.SenderRole;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ChatMessageDto {
	private Long id;
	private String roomId;
	private String senderName;
	private SenderRole senderRole;
	private String content;
	private String timestamp;
	private String type;
}

