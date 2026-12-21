package com.hoanganh.baitap11.dto;


import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StaffOnlineRequest {
	private String staffId;
	private String staffName;
}

