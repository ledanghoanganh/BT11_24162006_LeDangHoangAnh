package com.hoanganh.baitap11;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = "app.chat.wait-timeout-seconds=2")
class WebSocketEndToEndTest {

	@LocalServerPort
	int port;

	private final HttpClient http = HttpClient.newHttpClient();

	private String get(String path) throws Exception {
		HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
				HttpResponse.BodyHandlers.ofString());
		assertThat(r.statusCode()).as(path).isEqualTo(200);
		return r.body();
	}

	private StompSession connect() throws Exception {
		WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
		client.setMessageConverter(new JacksonJsonMessageConverter());
		return client.connectAsync("ws://localhost:" + port + "/ws-chat-raw", new StompSessionHandlerAdapter() {
		}).get(5, TimeUnit.SECONDS);
	}

	private BlockingQueue<Map<String, Object>> subscribe(StompSession s, String dest) {
		BlockingQueue<Map<String, Object>> q = new LinkedBlockingQueue<>();
		s.subscribe(dest, new StompFrameHandler() {
			@Override
			public Type getPayloadType(StompHeaders headers) {
				return Map.class;
			}

			@SuppressWarnings("unchecked")
			@Override
			public void handleFrame(StompHeaders headers, Object payload) {
				q.add((Map<String, Object>) payload);
			}
		});
		return q;
	}

	private Map<String, Object> next(BlockingQueue<Map<String, Object>> q, String type) throws Exception {
		long end = System.currentTimeMillis() + 5000;
		while (System.currentTimeMillis() < end) {
			Map<String, Object> m = q.poll(500, TimeUnit.MILLISECONDS);
			if (m != null && (type == null || type.equals(m.get("type")))) {
				return m;
			}
		}
		throw new AssertionError("Khong nhan duoc su kien " + type);
	}

	@Test
	void pagesAndApiRespond() throws Exception {
		assertThat(get("/")).contains("Chat với nhân viên");
		assertThat(get("/staff")).contains("Bắt đầu trực");
		assertThat(get("/api/chat/status")).contains("onlineStaffCount");
	}

	@Test
	void fullChatFlowOverWebSocket() throws Exception {
		StompSession staff = connect();
		StompSession customer = connect();

		BlockingQueue<Map<String, Object>> staffQ = subscribe(staff, "/topic/staff/s1");
		BlockingQueue<Map<String, Object>> custQ = subscribe(customer, "/topic/customer/c1");
		Thread.sleep(300);

		staff.send("/app/staff/online", Map.of("staffId", "s1", "staffName", "An"));
		next(staffQ, "STAFF_ONLINE");

		customer.send("/app/customer/request", Map.of("customerId", "c1", "customerName", "Binh"));
		next(custQ, "WAITING");
		Map<String, Object> incoming = next(staffQ, "INCOMING_REQUEST");
		String roomId = (String) incoming.get("roomId");

		staff.send("/app/staff/accept", Map.of("staffId", "s1", "roomId", roomId));
		next(custQ, "MATCHED");
		next(staffQ, "MATCHED");

		BlockingQueue<Map<String, Object>> roomCust = subscribe(customer, "/topic/room/" + roomId);
		BlockingQueue<Map<String, Object>> roomStaff = subscribe(staff, "/topic/room/" + roomId);
		Thread.sleep(300);

		customer.send("/app/chat.send", Map.of("roomId", roomId, "senderId", "c1", "senderName", "Binh",
				"senderRole", "CUSTOMER", "content", "Xin chao"));
		assertThat(next(roomStaff, "CHAT").get("content")).isEqualTo("Xin chao");
		assertThat(next(roomCust, "CHAT").get("content")).isEqualTo("Xin chao");

		staff.send("/app/chat.send", Map.of("roomId", roomId, "senderId", "s1", "senderName", "An", "senderRole",
				"STAFF", "content", "Chao ban"));
		assertThat(next(roomCust, "CHAT").get("content")).isEqualTo("Chao ban");

		staff.send("/app/chat.end", Map.of("roomId", roomId, "senderName", "An", "senderRole", "STAFF"));
		next(roomCust, "ENDED");
		next(roomStaff, "ENDED");

		staff.send("/app/staff/offline", Map.of("staffId", "s1"));
		Thread.sleep(200);
		customer.disconnect();
		staff.disconnect();

		assertThat(get("/api/chat/sessions")).contains(roomId).contains("ENDED");
		String msgs = get("/api/chat/sessions/" + roomId + "/messages");
		assertThat(msgs).contains("Xin chao").contains("Chao ban");
	}

	@Test
	void timeoutWhenNoStaff() throws Exception {
		StompSession customer = connect();
		BlockingQueue<Map<String, Object>> custQ = subscribe(customer, "/topic/customer/c2");
		Thread.sleep(300);
		customer.send("/app/customer/request", Map.of("customerId", "c2", "customerName", "Chi"));
		next(custQ, "WAITING");
		Map<String, Object> t = next(custQ, "TIMEOUT");
		assertThat((String) t.get("message")).contains("30 phút - 1 giờ");
		customer.disconnect();
	}
}
