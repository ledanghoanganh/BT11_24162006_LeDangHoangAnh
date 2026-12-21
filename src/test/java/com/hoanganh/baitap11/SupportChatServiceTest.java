package com.hoanganh.baitap11;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import com.hoanganh.baitap11.dto.ChatMessageRequest;
import com.hoanganh.baitap11.model.ChatMessage;
import com.hoanganh.baitap11.model.ChatSession;
import com.hoanganh.baitap11.model.ChatSessionStatus;
import com.hoanganh.baitap11.model.SenderRole;
import com.hoanganh.baitap11.repository.ChatSessionRepository;
import com.hoanganh.baitap11.service.SupportChatService;

@SpringBootTest
@TestPropertySource(properties = "app.chat.wait-timeout-seconds=1")
class SupportChatServiceTest {

	@Autowired
	SupportChatService service;

	@Autowired
	ChatSessionRepository sessionRepository;

	@AfterEach
	void cleanup() {
		service.setStaffOffline("staff-1");
		service.setStaffOffline("staff-2");
		service.handleSessionDisconnect("sess-staff");
		service.handleSessionDisconnect("sess-staff-2");
		service.handleSessionDisconnect("sess-cust");
		service.handleSessionDisconnect("sess-c1");
		service.handleSessionDisconnect("sess-c2");
		service.handleSessionDisconnect("sess-c3");
	}

	private ChatSession session(String roomId) {
		return sessionRepository.findByRoomId(roomId).orElseThrow();
	}

	@Test
	void happyPath_staffOnline_chat_end() {
		service.registerStaffOnline("staff-1", "An", "sess-staff");
		String roomId = service.requestSupport("cust-1", "Binh", "sess-cust");
		assertThat(session(roomId).getStatus()).isEqualTo(ChatSessionStatus.WAITING);

		service.acceptSupportRequest("staff-1", roomId);
		assertThat(session(roomId).getStatus()).isEqualTo(ChatSessionStatus.ACTIVE);
		assertThat(service.getSystemStatus().getActiveRoomCount()).isEqualTo(1);

		service.sendMessage(ChatMessageRequest.builder().roomId(roomId).senderName("Binh")
				.senderRole(SenderRole.CUSTOMER).content("Xin chao").build());
		service.sendMessage(ChatMessageRequest.builder().roomId(roomId).senderName("An")
				.senderRole(SenderRole.STAFF).content("Chao ban").build());

		service.endChat(roomId, "Binh", SenderRole.CUSTOMER);
		assertThat(session(roomId).getStatus()).isEqualTo(ChatSessionStatus.ENDED);
		assertThat(service.getSystemStatus().getActiveRoomCount()).isEqualTo(0);
		assertThat(service.getSystemStatus().getAvailableStaffCount()).isEqualTo(1);

		List<ChatMessage> msgs = service.getMessagesByRoomId(roomId);
		assertThat(msgs).extracting(ChatMessage::getContent).contains("Xin chao", "Chao ban");

		// tin nhan sau khi ket thuc bi bo qua
		int before = service.getMessagesByRoomId(roomId).size();
		service.sendMessage(ChatMessageRequest.builder().roomId(roomId).senderName("Binh")
				.senderRole(SenderRole.CUSTOMER).content("con do khong").build());
		assertThat(service.getMessagesByRoomId(roomId)).hasSize(before);
	}

	@Test
	void timeoutPath_noStaffOnline() throws Exception {
		String roomId = service.requestSupport("cust-2", "Chi", "sess-cust");
		assertThat(service.getSystemStatus().getWaitingCustomerCount()).isEqualTo(1);
		Thread.sleep(2200);
		assertThat(session(roomId).getStatus()).isEqualTo(ChatSessionStatus.TIMEOUT);
		assertThat(service.getSystemStatus().getWaitingCustomerCount()).isEqualTo(0);
		assertThat(service.getMessagesByRoomId(roomId)).extracting(ChatMessage::getContent)
				.anyMatch(c -> c.contains("30 phút - 1 giờ"));
	}

	@Test
	void lateStaff_comesOnlineBeforeTimeout() {
		String roomId = service.requestSupport("cust-3", "Dung", "sess-cust");
		service.registerStaffOnline("staff-1", "An", "sess-staff");
		// nhan vien vua online se nhan yeu cau dang cho, nen chap nhan duoc
		service.acceptSupportRequest("staff-1", roomId);
		assertThat(session(roomId).getStatus()).isEqualTo(ChatSessionStatus.ACTIVE);
		service.endChat(roomId, "An", SenderRole.STAFF);
		assertThat(session(roomId).getStatus()).isEqualTo(ChatSessionStatus.ENDED);
	}

	@Test
	void abruptDisconnect_closesRoomAndFreesStaff() {
		service.registerStaffOnline("staff-1", "An", "sess-staff");
		String roomId = service.requestSupport("cust-4", "Em", "sess-cust");
		service.acceptSupportRequest("staff-1", roomId);

		service.handleSessionDisconnect("sess-cust");

		assertThat(session(roomId).getStatus()).isEqualTo(ChatSessionStatus.ENDED);
		assertThat(service.getSystemStatus().getActiveRoomCount()).isEqualTo(0);
		assertThat(service.getSystemStatus().getAvailableStaffCount()).isEqualTo(1);
	}

	@Test
	void twoStaffThreeCustomers_declinePromotesThirdCustomerAndPreservesFirstInQueue() {
		service.registerStaffOnline("staff-1", "NV1", "sess-staff");
		service.registerStaffOnline("staff-2", "NV2", "sess-staff-2");

		String r1 = service.requestSupport("c1", "KH1", "sess-c1");
		String r2 = service.requestSupport("c2", "KH2", "sess-c2");
		String r3 = service.requestSupport("c3", "KH3", "sess-c3");

		// NV1 tu choi KH1 -> KH1 van cho NV2, con NV1 nhan KH3
		service.declineSupportRequest("staff-1", r1);
		assertThat(session(r1).getStatus()).isEqualTo(ChatSessionStatus.WAITING);

		service.acceptSupportRequest("staff-1", r3);
		assertThat(session(r3).getStatus()).isEqualTo(ChatSessionStatus.ACTIVE);

		// NV2 chat xong voi KH2 -> NV2 ranh se nhan KH1 dang cho o dau hang doi
		service.acceptSupportRequest("staff-2", r2);
		assertThat(session(r2).getStatus()).isEqualTo(ChatSessionStatus.ACTIVE);
		service.endChat(r2, "NV2", SenderRole.STAFF);

		service.acceptSupportRequest("staff-2", r1);
		assertThat(session(r1).getStatus()).isEqualTo(ChatSessionStatus.ACTIVE);
	}

	@Test
	void allStaffDecline_requeuesAndTimesOut() throws Exception {
		service.registerStaffOnline("staff-1", "NV1", "sess-staff");
		service.registerStaffOnline("staff-2", "NV2", "sess-staff-2");

		String r1 = service.requestSupport("c1", "KH1", "sess-c1");
		String r2 = service.requestSupport("c2", "KH2", "sess-c2");

		service.declineSupportRequest("staff-1", r1);
		service.acceptSupportRequest("staff-2", r2);
		service.endChat(r2, "NV2", SenderRole.STAFF);

		// NV2 cung tu choi KH1 -> KH1 bi day xuong cuoi hang doi va cho het timeout
		service.declineSupportRequest("staff-2", r1);
		assertThat(session(r1).getStatus()).isEqualTo(ChatSessionStatus.WAITING);

		Thread.sleep(1500);
		assertThat(session(r1).getStatus()).isEqualTo(ChatSessionStatus.TIMEOUT);
	}
}
