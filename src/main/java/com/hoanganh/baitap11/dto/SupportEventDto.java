package com.hoanganh.baitap11.dto;


import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SupportEventDto {
	private String type;
	private String roomId;
	private String customerId;
	private String customerName;
	private String staffId;
	private String staffName;
	private String message;
	private int waitSeconds;
	private String timestamp;
}

