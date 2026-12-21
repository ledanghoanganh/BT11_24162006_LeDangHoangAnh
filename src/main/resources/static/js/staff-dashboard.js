(function () {
	'use strict';

	var $ = function (id) { return document.getElementById(id); };
	var staffId = 's-' + Math.random().toString(36).slice(2, 10);
	var staffName = '';
	var stompClient = null;
	var roomSub = null;
	var roomId = null;
	var pendingRoomId = null;

	function setBadge(on) {
		var b = $('ws-badge');
		b.textContent = on ? 'WebSocket: Đã kết nối' : 'WebSocket: Đã ngắt kết nối';
		b.className = 'badge ' + (on ? 'on' : 'off');
	}

	function beep() {
		try {
			var ctx = new (window.AudioContext || window.webkitAudioContext)();
			var o = ctx.createOscillator();
			var g = ctx.createGain();
			o.connect(g); g.connect(ctx.destination);
			o.frequency.value = 880; g.gain.value = 0.08;
			o.start(); o.stop(ctx.currentTime + 0.25);
		} catch (e) { }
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

	function hideIncoming() { $('incoming').classList.add('hidden'); pendingRoomId = null; }

	function leaveRoom() {
		if (roomSub) { try { roomSub.unsubscribe(); } catch (e) { } roomSub = null; }
		roomId = null;
		$('chat-area').classList.add('hidden');
		$('staff-status').textContent = 'Đang trực - chờ khách hàng...';
		loadHistory();
	}

	function goOnline() {
		staffName = $('staff-name').value.trim() || 'Nhân viên Hỗ trợ';
		stompClient = Stomp.over(new SockJS('/ws-chat'));
		stompClient.debug = null;
		stompClient.connect({}, function () {
			setBadge(true);
			stompClient.subscribe('/topic/staff/' + staffId, onStaffEvent);
			stompClient.subscribe('/topic/system/status', function (f) { renderStatus(JSON.parse(f.body)); });
			stompClient.send('/app/staff/online', {}, JSON.stringify({ staffId: staffId, staffName: staffName }));
			$('login-area').classList.add('hidden');
			$('online-area').classList.remove('hidden');
			loadHistory();
		}, function () {
			setBadge(false);
			$('login-area').classList.remove('hidden');
			$('online-area').classList.add('hidden');
		});
	}

	function goOffline() {
		if (stompClient) {
			try { stompClient.send('/app/staff/offline', {}, JSON.stringify({ staffId: staffId })); } catch (e) { }
			try { stompClient.disconnect(function () { }); } catch (e) { }
			stompClient = null;
		}
		hideIncoming();
		leaveRoom();
		setBadge(false);
		$('login-area').classList.remove('hidden');
		$('online-area').classList.add('hidden');
	}

	function onStaffEvent(frame) {
		var e = JSON.parse(frame.body);
		if (e.type === 'INCOMING_REQUEST') {
			pendingRoomId = e.roomId;
			$('incoming-text').textContent = e.message;
			$('incoming').classList.remove('hidden');
			beep();
		} else if (e.type === 'REQUEST_CANCELLED' || e.type === 'REQUEST_EXPIRED') {
			if (e.roomId === pendingRoomId) { hideIncoming(); }
		} else if (e.type === 'MATCHED') {
			hideIncoming();
			roomId = e.roomId;
			$('chat-body').innerHTML = '';
			$('chat-customer').textContent = e.customerName;
			$('chat-area').classList.remove('hidden');
			$('staff-status').textContent = 'Đang hỗ trợ khách hàng ' + e.customerName;
			roomSub = stompClient.subscribe('/topic/room/' + roomId, onRoomMessage);
			setChatEnabled(true);
			addMsg('system', '', 'Đã kết nối với khách hàng ' + e.customerName + '.');
		}
	}

	function setChatEnabled(on) {
		$('msg-input').disabled = !on;
		$('btn-send').disabled = !on;
		$('btn-end').disabled = !on;
	}

	function onRoomMessage(frame) {
		var m = JSON.parse(frame.body);
		if (m.type === 'ENDED') {
			addMsg('system', '', m.content);
			setChatEnabled(false);
			setTimeout(leaveRoom, 1500);
		} else if (m.senderRole === 'SYSTEM') {
			addMsg('system', '', m.content);
		} else {
			addMsg(m.senderRole === 'STAFF' ? 'me' : 'other', m.senderName, m.content, m.timestamp);
		}
	}

	function sendMessage() {
		var input = $('msg-input');
		var text = input.value.trim();
		if (!text || !roomId) { return; }
		stompClient.send('/app/chat.send', {}, JSON.stringify({
			roomId: roomId, senderId: staffId, senderName: staffName, senderRole: 'STAFF', content: text
		}));
		input.value = '';
	}

	function renderStatus(s) {
		$('m-online').textContent = s.onlineStaffCount;
		$('m-available').textContent = s.availableStaffCount;
		$('m-waiting').textContent = s.waitingCustomerCount;
		$('m-active').textContent = s.activeRoomCount;
	}

	function loadStatus() {
		fetch('/api/chat/status').then(function (r) { return r.json(); }).then(renderStatus).catch(function () { });
	}

	function loadHistory() {
		fetch('/api/chat/sessions').then(function (r) { return r.json(); }).then(function (list) {
			var box = $('history');
			box.innerHTML = '';
			if (!list.length) { box.textContent = 'Chưa có cuộc trò chuyện nào.'; return; }
			list.forEach(function (s) {
				var d = document.createElement('div');
				d.className = 'history-item';
				var title = document.createElement('b');
				title.textContent = s.customerName + ' ↔ ' + (s.staffName || '(chưa có NV)');
				var tag = document.createElement('span');
				tag.className = 'tag ' + s.status;
				tag.textContent = s.status;
				d.appendChild(title); d.appendChild(tag);
				d.addEventListener('click', function () { showDetail(s.roomId); });
				box.appendChild(d);
			});
		}).catch(function () { });
	}

	function showDetail(id) {
		fetch('/api/chat/sessions/' + id + '/messages').then(function (r) { return r.json(); }).then(function (msgs) {
			var box = $('history-detail');
			box.innerHTML = '';
			box.classList.remove('hidden');
			if (!msgs.length) { box.textContent = 'Không có tin nhắn.'; return; }
			msgs.forEach(function (m) {
				var p = document.createElement('div');
				p.textContent = '[' + (m.sentAt || '').substring(11, 19) + '] ' + m.senderName + ': ' + m.content;
				box.appendChild(p);
			});
		});
	}

	$('btn-online').addEventListener('click', goOnline);
	$('btn-offline').addEventListener('click', goOffline);
	$('btn-accept').addEventListener('click', function () {
		if (pendingRoomId) { stompClient.send('/app/staff/accept', {}, JSON.stringify({ staffId: staffId, roomId: pendingRoomId })); }
	});
	$('btn-decline').addEventListener('click', function () {
		if (pendingRoomId) { stompClient.send('/app/staff/decline', {}, JSON.stringify({ staffId: staffId, roomId: pendingRoomId })); }
		hideIncoming();
	});
	$('btn-send').addEventListener('click', sendMessage);
	$('msg-input').addEventListener('keydown', function (ev) { if (ev.key === 'Enter') { sendMessage(); } });
	$('btn-end').addEventListener('click', function () {
		if (roomId) { stompClient.send('/app/chat.end', {}, JSON.stringify({ roomId: roomId, senderName: staffName, senderRole: 'STAFF' })); }
	});
	$('btn-refresh').addEventListener('click', function () { loadHistory(); loadStatus(); });
	window.addEventListener('beforeunload', function () { if (stompClient) { try { stompClient.disconnect(); } catch (e) { } } });

	loadStatus();
	loadHistory();
})();
