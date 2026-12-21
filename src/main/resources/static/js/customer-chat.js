(function () {
	'use strict';

	var $ = function (id) { return document.getElementById(id); };
	var customerId = 'c-' + Math.random().toString(36).slice(2, 10);
	var customerName = '';
	var roomId = null;
	var stompClient = null;
	var roomSub = null;
	var countdownTimer = null;

	function setBadge(on) {
		var b = $('ws-badge');
		b.textContent = on ? 'WebSocket: Đã kết nối' : 'WebSocket: Đã ngắt kết nối';
		b.className = 'badge ' + (on ? 'on' : 'off');
	}

	function show(view) {
		['view-start', 'view-waiting', 'chat-body', 'chat-footer', 'view-ended'].forEach(function (id) {
			$(id).classList.add('hidden');
		});
		view.forEach(function (id) { $(id).classList.remove('hidden'); });
	}

	function addMsg(kind, name, text, time) {
		var d = document.createElement('div');
		d.className = 'msg ' + kind;
		if (kind !== 'system') {
			var m = document.createElement('div');
			m.className = 'meta';
			m.textContent = name + ' · ' + time;
			d.appendChild(m);
		}
		var t = document.createElement('div');
		t.textContent = text;
		d.appendChild(t);
		var body = $('chat-body');
		body.appendChild(d);
		body.scrollTop = body.scrollHeight;
	}

	function setChatEnabled(on) {
		$('msg-input').disabled = !on;
		$('btn-send').disabled = !on;
		$('btn-end').disabled = !on;
		if (on) { $('msg-input').focus(); }
	}

	function startCountdown(seconds) {
		stopCountdown();
		var left = seconds;
		$('countdown').textContent = left + 's';
		countdownTimer = setInterval(function () {
			left--;
			if (left < 0) { left = 0; }
			$('countdown').textContent = left + 's';
		}, 1000);
	}

	function stopCountdown() {
		if (countdownTimer) { clearInterval(countdownTimer); countdownTimer = null; }
	}

	function disconnect() {
		stopCountdown();
		if (roomSub) { try { roomSub.unsubscribe(); } catch (e) { } roomSub = null; }
		if (stompClient) {
			try { stompClient.disconnect(function () { }); } catch (e) { }
			stompClient = null;
		}
		setBadge(false);
		setChatEnabled(false);
	}

	function connect() {
		customerName = $('customer-name').value.trim() || 'Khách hàng';
		$('chat-body').innerHTML = '';
		var socket = new SockJS('/ws-chat');
		stompClient = Stomp.over(socket);
		stompClient.debug = null;
		stompClient.connect({}, function () {
			setBadge(true);
			stompClient.subscribe('/topic/customer/' + customerId, onCustomerEvent);
			stompClient.send('/app/customer/request', {}, JSON.stringify({ customerId: customerId, customerName: customerName }));
			$('waiting-text').textContent = 'Đang gửi yêu cầu...';
			show(['view-waiting']);
		}, function () {
			if (stompClient) { disconnect(); }
			addMsg('system', '', 'Mất kết nối tới máy chủ.');
			show(['chat-body', 'view-ended']);
		});
	}

	function onCustomerEvent(frame) {
		var e = JSON.parse(frame.body);
		if (e.type === 'WAITING') {
			roomId = e.roomId;
			$('waiting-text').textContent = e.message;
			if (!countdownTimer) { startCountdown(e.waitSeconds); }
			show(['view-waiting']);
		} else if (e.type === 'MATCHED') {
			stopCountdown();
			roomId = e.roomId;
			roomSub = stompClient.subscribe('/topic/room/' + roomId, onRoomMessage);
			show(['chat-body', 'chat-footer']);
			setChatEnabled(true);
			addMsg('system', '', e.message);
		} else if (e.type === 'TIMEOUT') {
			addMsg('system', '', e.message);
			disconnect();
			show(['chat-body', 'view-ended']);
		}
	}

	function onRoomMessage(frame) {
		var m = JSON.parse(frame.body);
		if (m.type === 'ENDED') {
			addMsg('system', '', m.content);
			disconnect();
			show(['chat-body', 'view-ended']);
		} else if (m.senderRole === 'SYSTEM') {
			addMsg('system', '', m.content);
		} else {
			addMsg(m.senderRole === 'CUSTOMER' ? 'me' : 'other', m.senderName, m.content, m.timestamp);
		}
	}

	function sendMessage() {
		var input = $('msg-input');
		var text = input.value.trim();
		if (!text || !stompClient || !roomId) { return; }
		stompClient.send('/app/chat.send', {}, JSON.stringify({
			roomId: roomId, senderId: customerId, senderName: customerName, senderRole: 'CUSTOMER', content: text
		}));
		input.value = '';
	}

	$('chat-launcher').addEventListener('click', function () { $('chat-box').classList.toggle('open'); });
	$('chat-close').addEventListener('click', function () { $('chat-box').classList.remove('open'); });
	$('btn-connect').addEventListener('click', connect);
	$('btn-cancel').addEventListener('click', function () {
		if (stompClient) {
			stompClient.send('/app/customer/cancel', {}, JSON.stringify({ customerId: customerId }));
		}
		disconnect();
		show(['view-start']);
	});
	$('btn-send').addEventListener('click', sendMessage);
	$('msg-input').addEventListener('keydown', function (ev) { if (ev.key === 'Enter') { sendMessage(); } });
	$('btn-end').addEventListener('click', function () {
		if (stompClient && roomId) {
			stompClient.send('/app/chat.end', {}, JSON.stringify({ roomId: roomId, senderName: customerName, senderRole: 'CUSTOMER' }));
		}
	});
	$('btn-reconnect').addEventListener('click', function () { show(['view-start']); });
	window.addEventListener('beforeunload', function () { if (stompClient) { try { stompClient.disconnect(); } catch (e) { } } });

	show(['view-start']);
})();
