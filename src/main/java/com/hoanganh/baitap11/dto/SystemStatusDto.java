package com.hoanganh.baitap11.dto;


import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SystemStatusDto {
	private int onlineStaffCount;
	private int availableStaffCount;
	private int waitingCustomerCount;
	private int activeRoomCount;
	private int waitTimeoutSeconds;
}

