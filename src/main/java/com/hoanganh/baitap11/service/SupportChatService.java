package com.hoanganh.baitap11.service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import com.hoanganh.baitap11.dto.ChatMessageDto;
import com.hoanganh.baitap11.dto.ChatMessageRequest;
import com.hoanganh.baitap11.dto.SupportEventDto;
import com.hoanganh.baitap11.dto.SystemStatusDto;
import com.hoanganh.baitap11.model.ChatMessage;
import com.hoanganh.baitap11.model.ChatSession;
import com.hoanganh.baitap11.model.ChatSessionStatus;
import com.hoanganh.baitap11.model.SenderRole;
import com.hoanganh.baitap11.repository.ChatMessageRepository;
import com.hoanganh.baitap11.repository.ChatSessionRepository;

import jakarta.annotation.PreDestroy;

/**
 * Xu ly ghep cap khach hang - nhan vien, thoi gian cho, gui nhan tin va luu H2.
 */
@Service
public class SupportChatService {

	public static final String TIMEOUT_MESSAGE = "Hiện không có nhân viên hỗ trợ nào đang trực trong thời gian chờ. "
			+ "Quý khách vui lòng quay lại sau khoảng 30 phút - 1 giờ nhé!";
	public static final String BUSY_MESSAGE = "Hiện nhân viên hỗ trợ đang bận. "
			+ "Quý khách vui lòng quay lại sau khoảng 30 phút - 1 giờ nhé!";

	private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

	private final SimpMessagingTemplate messagingTemplate;
	private final ChatSessionRepository sessionRepository;
	private final ChatMessageRepository messageRepository;
	private final int waitTimeoutSeconds;

	private final Object lock = new Object();
	private final Map<String, OnlineStaff> onlineStaffById = new LinkedHashMap<>();
	private final Map<String, WaitingCustomer> waitingByRoomId = new LinkedHashMap<>();
	private final Map<String, ActiveRoom> activeRoomsById = new HashMap<>();
	private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);

	public SupportChatService(SimpMessagingTemplate messagingTemplate, ChatSessionRepository sessionRepository,
			ChatMessageRepository messageRepository,
			@Value("${app.chat.wait-timeout-seconds:20}") int waitTimeoutSeconds) {
		this.messagingTemplate = messagingTemplate;
		this.sessionRepository = sessionRepository;
		this.messageRepository = messageRepository;
		this.waitTimeoutSeconds = waitTimeoutSeconds;
	}

	@PreDestroy
	public void shutdown() {
		scheduler.shutdownNow();
	}

	// ------------------------------------------------------------------
	// Nhan vien
	// ------------------------------------------------------------------

	public void registerStaffOnline(String staffId, String staffName, String sessionId) {
		if (isBlank(staffId)) {
			return;
		}
		synchronized (lock) {
			String name = isBlank(staffName) ? "Nhân viên Hỗ trợ" : staffName.trim();
			OnlineStaff staff = onlineStaffById.get(staffId);
			if (staff == null) {
				staff = new OnlineStaff(staffId, name, sessionId);
				onlineStaffById.put(staffId, staff);
			} else {
				staff.staffName = name;
				staff.sessionId = sessionId;
			}
			sendToStaff(staffId, SupportEventDto.builder().type("STAFF_ONLINE").staffId(staffId).staffName(name)
					.message("Bạn đang online. Hệ thống sẽ thông báo khi có khách hàng cần hỗ trợ.").build());
			assignNextWaitingCustomerToStaff(staff);
			broadcastStatus();
		}
	}

	public void setStaffOffline(String staffId) {
		synchronized (lock) {
			OnlineStaff staff = onlineStaffById.remove(staffId);
			if (staff == null) {
				return;
			}
			if (staff.currentRoomId != null) {
				WaitingCustomer waiting = waitingByRoomId.get(staff.currentRoomId);
				if (waiting != null) {
					waiting.assignedStaffId = null;
					OnlineStaff other = findAvailableStaffForCustomer(waiting);
					if (other != null) {
						assignWaitingToStaff(waiting, other);
					}
				} else if (activeRoomsById.containsKey(staff.currentRoomId)) {
					closeRoom(staff.currentRoomId, staff.staffName + " (mất kết nối)", false);
				}
			}
			broadcastStatus();
		}
	}

	public void acceptSupportRequest(String staffId, String roomId) {
		synchronized (lock) {
			OnlineStaff staff = onlineStaffById.get(staffId);
			WaitingCustomer waiting = waitingByRoomId.get(roomId);
			if (staff == null || waiting == null || !staffId.equals(waiting.assignedStaffId)) {
				sendToStaff(staffId, SupportEventDto.builder().type("REQUEST_EXPIRED").roomId(roomId)
						.message("Yêu cầu này không còn hiệu lực.").build());
				return;
			}
			cancelTimer(waiting);
			waitingByRoomId.remove(roomId);
			activeRoomsById.put(roomId, new ActiveRoom(roomId, waiting.customerId, waiting.customerName,
					waiting.sessionId, staff.staffId, staff.staffName));
			staff.busy = true;
			staff.currentRoomId = roomId;

			updateSession(roomId, s -> {
				s.setStatus(ChatSessionStatus.ACTIVE);
				s.setStaffName(staff.staffName);
				s.setConnectedAt(LocalDateTime.now());
			});
			saveMessage(roomId, "Hệ thống", SenderRole.SYSTEM,
					"Nhân viên " + staff.staffName + " đã kết nối và sẵn sàng hỗ trợ bạn.");

			SupportEventDto matched = SupportEventDto.builder().type("MATCHED").roomId(roomId)
					.customerId(waiting.customerId).customerName(waiting.customerName).staffId(staff.staffId)
					.staffName(staff.staffName)
					.message("Nhân viên " + staff.staffName + " đã kết nối và sẵn sàng hỗ trợ bạn.").build();
			sendToCustomer(waiting.customerId, matched);
			sendToStaff(staff.staffId, matched);
			broadcastStatus();
		}
	}

	public void declineSupportRequest(String staffId, String roomId) {
		synchronized (lock) {
			OnlineStaff staff = onlineStaffById.get(staffId);
			WaitingCustomer waiting = waitingByRoomId.get(roomId);
			if (staff != null && roomId != null && roomId.equals(staff.currentRoomId)) {
				staff.busy = false;
				staff.currentRoomId = null;
			}
			if (waiting == null || !staffId.equals(waiting.assignedStaffId)) {
				return;
			}
			waiting.assignedStaffId = null;
			waiting.declinedStaffIds.add(staffId);

			OnlineStaff other = findAvailableStaffForCustomer(waiting);
			if (other != null) {
				assignWaitingToStaff(waiting, other);
			} else if (onlineStaffById.keySet().stream().allMatch(waiting.declinedStaffIds::contains)) {
				// Tat ca nhan vien dang online deu da tu choi -> day xuong cuoi hang doi cho den khi het timeout
				waitingByRoomId.remove(roomId);
				waitingByRoomId.put(roomId, waiting);
				sendToCustomer(waiting.customerId, SupportEventDto.builder().type("WAITING").roomId(roomId)
						.customerId(waiting.customerId).customerName(waiting.customerName)
						.message("Nhân viên hiện đang bận. Yêu cầu của bạn đang tiếp tục chờ...")
						.waitSeconds(waitTimeoutSeconds).build());
			}

			// Don khach hang tiep theo trong hang doi (vi du KH3) len cho nhan vien vua tu choi
			if (staff != null && !staff.busy) {
				assignNextWaitingCustomerToStaff(staff);
			}
			broadcastStatus();
		}
	}

	// ------------------------------------------------------------------
	// Khach hang
	// ------------------------------------------------------------------

	public String requestSupport(String customerId, String customerName, String sessionId) {
		if (isBlank(customerId)) {
			return null;
		}
		synchronized (lock) {
			// huy yeu cau cu (neu co)
			WaitingCustomer old = findWaitingByCustomer(customerId);
			if (old != null) {
				cancelWaitingInternal(old, "Khách hàng gửi yêu cầu mới", false);
			}
			String name = isBlank(customerName) ? "Khách hàng" : customerName.trim();
			String roomId = UUID.randomUUID().toString();
			sessionRepository.save(ChatSession.builder().roomId(roomId).customerName(name)
					.status(ChatSessionStatus.WAITING).createdAt(LocalDateTime.now()).build());

			WaitingCustomer waiting = new WaitingCustomer(roomId, customerId, name, sessionId);
			waitingByRoomId.put(roomId, waiting);
			waiting.timeoutFuture = scheduler.schedule(() -> handleWaitTimeout(roomId), waitTimeoutSeconds,
					TimeUnit.SECONDS);

			OnlineStaff staff = findAvailableStaffForCustomer(waiting);
			String msg;
			if (staff != null) {
				assignWaitingToStaff(waiting, staff);
				msg = "Đã gửi thông báo đến nhân viên hỗ trợ. Vui lòng chờ trong giây lát...";
			} else {
				msg = "Hiện chưa có nhân viên rảnh. Hệ thống đang chờ nhân viên online...";
			}
			sendToCustomer(customerId, SupportEventDto.builder().type("WAITING").roomId(roomId)
					.customerId(customerId).customerName(name).message(msg).waitSeconds(waitTimeoutSeconds).build());
			broadcastStatus();
			return roomId;
		}
	}

	public void cancelWaitingRequest(String customerId) {
		synchronized (lock) {
			WaitingCustomer waiting = findWaitingByCustomer(customerId);
			if (waiting != null) {
				cancelWaitingInternal(waiting, "Khách hàng hủy yêu cầu", true);
				broadcastStatus();
			}
		}
	}

	public void handleWaitTimeout(String roomId) {
		synchronized (lock) {
			WaitingCustomer waiting = waitingByRoomId.remove(roomId);
			if (waiting == null) {
				return;
			}
			finishAsTimeout(waiting, "Không có nhân viên trực trong thời gian chờ", TIMEOUT_MESSAGE);
			broadcastStatus();
		}
	}

	// ------------------------------------------------------------------
	// Chat
	// ------------------------------------------------------------------

	public void sendMessage(ChatMessageRequest request) {
		if (request == null || isBlank(request.getContent()) || isBlank(request.getRoomId())) {
			return;
		}
		synchronized (lock) {
			ActiveRoom room = activeRoomsById.get(request.getRoomId());
			if (room == null) {
				return;
			}
			SenderRole role = request.getSenderRole() == SenderRole.STAFF ? SenderRole.STAFF : SenderRole.CUSTOMER;
			String name = isBlank(request.getSenderName())
					? (role == SenderRole.STAFF ? room.staffName : room.customerName)
					: request.getSenderName().trim();
			String content = request.getContent().trim();
			if (content.length() > 2000) {
				content = content.substring(0, 2000);
			}
			ChatMessage saved = saveMessage(room.roomId, name, role, content);
			messagingTemplate.convertAndSend("/topic/room/" + room.roomId, toDto(saved, "CHAT"));
		}
	}

	public void endChat(String roomId, String endedByName, SenderRole endedByRole) {
		synchronized (lock) {
			String by = isBlank(endedByName) ? (endedByRole == SenderRole.STAFF ? "nhân viên" : "khách hàng")
					: endedByName.trim();
			if (closeRoom(roomId, by, true)) {
				broadcastStatus();
			}
		}
	}

	public void handleSessionDisconnect(String sessionId) {
		if (sessionId == null) {
			return;
		}
		synchronized (lock) {
			for (OnlineStaff staff : new ArrayList<>(onlineStaffById.values())) {
				if (sessionId.equals(staff.sessionId)) {
					setStaffOffline(staff.staffId);
				}
			}
			for (WaitingCustomer waiting : new ArrayList<>(waitingByRoomId.values())) {
				if (sessionId.equals(waiting.sessionId)) {
					cancelWaitingInternal(waiting, "Khách hàng ngắt kết nối", true);
				}
			}
			for (ActiveRoom room : new ArrayList<>(activeRoomsById.values())) {
				if (sessionId.equals(room.customerSessionId)) {
					closeRoom(room.roomId, room.customerName + " (mất kết nối)", false);
				}
			}
			broadcastStatus();
		}
	}

	// ------------------------------------------------------------------
	// Truy van
	// ------------------------------------------------------------------

	public SystemStatusDto getSystemStatus() {
		synchronized (lock) {
			int available = (int) onlineStaffById.values().stream().filter(s -> !s.busy).count();
			return SystemStatusDto.builder().onlineStaffCount(onlineStaffById.size()).availableStaffCount(available)
					.waitingCustomerCount(waitingByRoomId.size()).activeRoomCount(activeRoomsById.size())
					.waitTimeoutSeconds(waitTimeoutSeconds).build();
		}
	}

	public List<ChatSession> getRecentSessions() {
		return sessionRepository.findTop20ByOrderByCreatedAtDesc();
	}

	public List<ChatMessage> getMessagesByRoomId(String roomId) {
		return messageRepository.findByRoomIdOrderBySentAtAscIdAsc(roomId);
	}

	// ------------------------------------------------------------------
	// Noi bo (goi trong synchronized(lock))
	// ------------------------------------------------------------------

	private OnlineStaff findAvailableStaffForCustomer(WaitingCustomer waiting) {
		for (OnlineStaff s : onlineStaffById.values()) {
			if (!s.busy && !waiting.declinedStaffIds.contains(s.staffId)) {
				return s;
			}
		}
		return null;
	}

	private WaitingCustomer findWaitingByCustomer(String customerId) {
		for (WaitingCustomer w : waitingByRoomId.values()) {
			if (w.customerId.equals(customerId)) {
				return w;
			}
		}
		return null;
	}

	private void assignWaitingToStaff(WaitingCustomer waiting, OnlineStaff staff) {
		staff.busy = true;
		staff.currentRoomId = waiting.roomId;
		waiting.assignedStaffId = staff.staffId;
		sendToStaff(staff.staffId, SupportEventDto.builder().type("INCOMING_REQUEST").roomId(waiting.roomId)
				.customerId(waiting.customerId).customerName(waiting.customerName).staffId(staff.staffId)
				.message("Khách hàng " + waiting.customerName + " cần được hỗ trợ.").waitSeconds(waitTimeoutSeconds)
				.build());
	}

	private void assignNextWaitingCustomerToStaff(OnlineStaff staff) {
		if (staff.busy) {
			return;
		}
		for (WaitingCustomer w : waitingByRoomId.values()) {
			if (w.assignedStaffId == null && !w.declinedStaffIds.contains(staff.staffId)) {
				assignWaitingToStaff(w, staff);
				sendToCustomer(w.customerId, SupportEventDto.builder().type("WAITING").roomId(w.roomId)
						.customerId(w.customerId).customerName(w.customerName)
						.message("Đã có nhân viên online, đang gửi thông báo đến nhân viên...")
						.waitSeconds(waitTimeoutSeconds).build());
				return;
			}
		}
	}

	private void cancelWaitingInternal(WaitingCustomer waiting, String reason, boolean persist) {
		cancelTimer(waiting);
		waitingByRoomId.remove(waiting.roomId);
		if (waiting.assignedStaffId != null) {
			OnlineStaff staff = onlineStaffById.get(waiting.assignedStaffId);
			if (staff != null) {
				staff.busy = false;
				staff.currentRoomId = null;
				sendToStaff(staff.staffId, SupportEventDto.builder().type("REQUEST_CANCELLED")
						.roomId(waiting.roomId).message("Khách hàng đã hủy yêu cầu hỗ trợ.").build());
				assignNextWaitingCustomerToStaff(staff);
			}
		}
		updateSession(waiting.roomId, s -> {
			s.setStatus(ChatSessionStatus.ENDED);
			s.setEndedAt(LocalDateTime.now());
			s.setEndReason(reason);
		});
	}

	private void finishAsTimeout(WaitingCustomer waiting, String reason, String customerMessage) {
		if (waiting.assignedStaffId != null) {
			OnlineStaff staff = onlineStaffById.get(waiting.assignedStaffId);
			if (staff != null) {
				staff.busy = false;
				staff.currentRoomId = null;
				sendToStaff(staff.staffId, SupportEventDto.builder().type("REQUEST_EXPIRED").roomId(waiting.roomId)
						.message("Yêu cầu hỗ trợ đã hết hạn.").build());
				assignNextWaitingCustomerToStaff(staff);
			}
		}
		updateSession(waiting.roomId, s -> {
			s.setStatus(ChatSessionStatus.TIMEOUT);
			s.setEndedAt(LocalDateTime.now());
			s.setEndReason(reason);
		});
		saveMessage(waiting.roomId, "Hệ thống", SenderRole.SYSTEM, customerMessage);
		sendToCustomer(waiting.customerId, SupportEventDto.builder().type("TIMEOUT").roomId(waiting.roomId)
				.customerId(waiting.customerId).customerName(waiting.customerName).message(customerMessage).build());
	}

	/** Dong phong chat dang hoat dong. Tra ve true neu phong ton tai. */
	private boolean closeRoom(String roomId, String endedBy, boolean persistWsNote) {
		ActiveRoom room = activeRoomsById.remove(roomId);
		if (room == null) {
			return false;
		}
		updateSession(roomId, s -> {
			s.setStatus(ChatSessionStatus.ENDED);
			s.setEndedAt(LocalDateTime.now());
			s.setEndReason("Kết thúc bởi " + endedBy);
		});
		ChatMessage saved = saveMessage(roomId, "Hệ thống", SenderRole.SYSTEM,
				"Cuộc trò chuyện đã kết thúc bởi " + endedBy + ". Kết nối WebSocket đã được ngắt.");
		messagingTemplate.convertAndSend("/topic/room/" + roomId, toDto(saved, "ENDED"));

		OnlineStaff staff = onlineStaffById.get(room.staffId);
		if (staff != null) {
			staff.busy = false;
			staff.currentRoomId = null;
			assignNextWaitingCustomerToStaff(staff);
		}
		return true;
	}

	private void cancelTimer(WaitingCustomer waiting) {
		if (waiting.timeoutFuture != null) {
			waiting.timeoutFuture.cancel(false);
		}
	}

	private void updateSession(String roomId, java.util.function.Consumer<ChatSession> updater) {
		sessionRepository.findByRoomId(roomId).ifPresent(s -> {
			updater.accept(s);
			sessionRepository.save(s);
		});
	}

	private ChatMessage saveMessage(String roomId, String senderName, SenderRole role, String content) {
		return messageRepository.save(ChatMessage.builder().roomId(roomId).senderName(senderName).senderRole(role)
				.content(content).sentAt(LocalDateTime.now()).build());
	}

	private ChatMessageDto toDto(ChatMessage m, String type) {
		return ChatMessageDto.builder().id(m.getId()).roomId(m.getRoomId()).senderName(m.getSenderName())
				.senderRole(m.getSenderRole()).content(m.getContent()).timestamp(m.getSentAt().format(TIME_FORMAT))
				.type(type).build();
	}

	private void sendToStaff(String staffId, SupportEventDto dto) {
		dto.setTimestamp(LocalDateTime.now().format(TIME_FORMAT));
		messagingTemplate.convertAndSend("/topic/staff/" + staffId, dto);
	}

	private void sendToCustomer(String customerId, SupportEventDto dto) {
		dto.setTimestamp(LocalDateTime.now().format(TIME_FORMAT));
		messagingTemplate.convertAndSend("/topic/customer/" + customerId, dto);
	}

	private void broadcastStatus() {
		int available = (int) onlineStaffById.values().stream().filter(s -> !s.busy).count();
		messagingTemplate.convertAndSend("/topic/system/status",
				SystemStatusDto.builder().onlineStaffCount(onlineStaffById.size()).availableStaffCount(available)
						.waitingCustomerCount(waitingByRoomId.size()).activeRoomCount(activeRoomsById.size())
						.waitTimeoutSeconds(waitTimeoutSeconds).build());
	}

	private static boolean isBlank(String s) {
		return s == null || s.isBlank();
	}

	// ------------------------------------------------------------------
	// Cau truc du lieu trong bo nho
	// ------------------------------------------------------------------

	private static class OnlineStaff {
		final String staffId;
		String staffName;
		String sessionId;
		boolean busy;
		String currentRoomId;

		OnlineStaff(String staffId, String staffName, String sessionId) {
			this.staffId = staffId;
			this.staffName = staffName;
			this.sessionId = sessionId;
		}
	}

	private static class WaitingCustomer {
		final String roomId;
		final String customerId;
		final String customerName;
		final String sessionId;
		String assignedStaffId;
		final Set<String> declinedStaffIds = new HashSet<>();
		ScheduledFuture<?> timeoutFuture;

		WaitingCustomer(String roomId, String customerId, String customerName, String sessionId) {
			this.roomId = roomId;
			this.customerId = customerId;
			this.customerName = customerName;
			this.sessionId = sessionId;
		}
	}

	private static class ActiveRoom {
		final String roomId;
		final String customerId;
		final String customerName;
		final String customerSessionId;
		final String staffId;
		final String staffName;

		ActiveRoom(String roomId, String customerId, String customerName, String customerSessionId, String staffId,
				String staffName) {
			this.roomId = roomId;
			this.customerId = customerId;
			this.customerName = customerName;
			this.customerSessionId = customerSessionId;
			this.staffId = staffId;
			this.staffName = staffName;
		}
	}
}
