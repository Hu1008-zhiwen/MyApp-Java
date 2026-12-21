/* ============================================================
   LinkChat 链聊 - 前端交互逻辑（原生 JS，无框架）
   ============================================================ */
(() => {
    'use strict';

    // ---------------- 工具函数 ----------------
    const $ = (sel, root = document) => root.querySelector(sel);
    const $$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));

    const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({
        '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    }[c]));

    const AVATAR_PALETTE = [
        ['#6366f1', '#8b5cf6'], ['#ec4899', '#f43f5e'], ['#f59e0b', '#f97316'],
        ['#10b981', '#0d9488'], ['#06b6d4', '#3b82f6'], ['#8b5cf6', '#d946ef'],
        ['#ef4444', '#f97316'], ['#14b8a6', '#22c55e'], ['#3b82f6', '#6366f1']
    ];

    function hashStr(s) {
        let h = 0;
        const str = String(s ?? '');
        for (let i = 0; i < str.length; i++) {
            h = (h * 31 + str.charCodeAt(i)) >>> 0;
        }
        return h;
    }

    function avatarStyle(name) {
        const pair = AVATAR_PALETTE[hashStr(name) % AVATAR_PALETTE.length];
        return `background:linear-gradient(135deg,${pair[0]},${pair[1]})`;
    }

    function firstChar(name) {
        const s = String(name ?? '?').trim();
        return s ? Array.from(s)[0].toUpperCase() : '?';
    }

    function avatarHtml(name, extraClass = '') {
        return `<div class="avatar ${extraClass}" style="${avatarStyle(name)}">${esc(firstChar(name))}</div>`;
    }

    function pad2(n) {
        return String(n).padStart(2, '0');
    }

    function toDate(value) {
        const d = new Date(value);
        return isNaN(d.getTime()) ? new Date() : d;
    }

    function fmtTime(value) {
        if (!value) return '';
        const d = toDate(value);
        const now = new Date();
        const hm = `${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
        if (d.toDateString() === now.toDateString()) return hm;
        const yesterday = new Date(now);
        yesterday.setDate(now.getDate() - 1);
        if (d.toDateString() === yesterday.toDateString()) return `昨天 ${hm}`;
        if (d.getFullYear() === now.getFullYear()) return `${d.getMonth() + 1}月${d.getDate()}日 ${hm}`;
        return `${d.getFullYear()}年${d.getMonth() + 1}月${d.getDate()}日 ${hm}`;
    }

    function toast(message, duration = 3000) {
        const box = $('#toast-container');
        const el = document.createElement('div');
        el.className = 'toast';
        el.textContent = message;
        box.appendChild(el);
        requestAnimationFrame(() => el.classList.add('show'));
        setTimeout(() => {
            el.classList.remove('show');
            setTimeout(() => el.remove(), 300);
        }, duration);
    }

    // ---------------- 全局状态 ----------------
    const state = {
        token: localStorage.getItem('linkchat_token') || null,
        user: null,
        loggedIn: false,
        ws: null,
        wsConnected: false,
        wsEverOpened: false,
        wsRetryTimer: null,
        heartbeatTimer: null,
        friends: [],
        requests: [],
        groups: [],
        onlineIds: new Set(),
        onlineUsers: [],
        searchResults: [],
        conversations: new Map(),   // key: "private:<userId>" | "group:<groupId>"
        activeConvKey: null,
        panel: 'messages',
        lastPanel: 'messages',
        contactsTab: 'friends',
        groupInfoId: null,
        msgPendingMap: new Map()    // tempId -> { convKey, msg }
    };

    // ---------------- REST 请求封装 ----------------
    async function api(path, options = {}) {
        const opts = { ...options };
        const headers = { ...(opts.headers || {}) };
        if (opts.body !== undefined && !(opts.body instanceof FormData)) {
            headers['Content-Type'] = 'application/json';
            opts.body = JSON.stringify(opts.body);
        }
        if (state.token) {
            headers['Authorization'] = 'Bearer ' + state.token;
        }
        opts.headers = headers;

        let res;
        try {
            res = await fetch(path, opts);
        } catch (e) {
            throw new Error('网络异常，请检查服务是否已启动');
        }
        const text = await res.text();
        let data = null;
        if (text) {
            try { data = JSON.parse(text); } catch (e) { data = null; }
        }
        if (!res.ok) {
            if (res.status === 401 && state.loggedIn) {
                handleSessionExpired();
            }
            throw new Error((data && data.error) || `请求失败 (${res.status})`);
        }
        return data;
    }

    // ============================================================
    // 启动 & 认证
    // ============================================================
    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        bindAuthEvents();
        bindAppEvents();

        if (state.token) {
            try {
                const me = await api('/api/auth/me');
                state.user = me;
                enterApp();
                return;
            } catch (e) {
                state.token = null;
                localStorage.removeItem('linkchat_token');
            }
        }
        showAuthView();
    }

    function showAuthView() {
        $('#auth-view').classList.remove('hidden');
        $('#app-view').classList.add('hidden');
    }

    function switchAuthTab(tab) {
        $$('.auth-tab').forEach((b) => b.classList.toggle('active', b.dataset.tab === tab));
        $('#login-form').classList.toggle('hidden', tab !== 'login');
        $('#register-form').classList.toggle('hidden', tab !== 'register');
        $('#login-error').textContent = '';
        $('#register-error').textContent = '';
    }

    function bindAuthEvents() {
        $$('.auth-tab').forEach((btn) => {
            btn.addEventListener('click', () => switchAuthTab(btn.dataset.tab));
        });
        $('#go-register').addEventListener('click', (e) => {
            e.preventDefault();
            switchAuthTab('register');
        });
        $('#go-login').addEventListener('click', (e) => {
            e.preventDefault();
            switchAuthTab('login');
        });
        $('#login-form').addEventListener('submit', handleLogin);
        $('#register-form').addEventListener('submit', handleRegister);
    }

    async function handleLogin(e) {
        e.preventDefault();
        const username = $('#login-username').value.trim();
        const password = $('#login-password').value;
        const errEl = $('#login-error');
        errEl.textContent = '';
        if (!username || !password) {
            errEl.textContent = '请输入用户名和密码';
            return;
        }
        const btn = e.target.querySelector('button[type="submit"]');
        btn.disabled = true;
        btn.textContent = '登录中…';
        try {
            const data = await api('/api/auth/login', { method: 'POST', body: { username, password } });
            onAuthSuccess(data);
        } catch (err) {
            errEl.textContent = err.message;
        } finally {
            btn.disabled = false;
            btn.textContent = '登 录';
        }
    }

    async function handleRegister(e) {
        e.preventDefault();
        const username = $('#reg-username').value.trim();
        const nickname = $('#reg-nickname').value.trim();
        const password = $('#reg-password').value;
        const password2 = $('#reg-password2').value;
        const errEl = $('#register-error');
        errEl.textContent = '';
        if (!/^[a-zA-Z0-9_]{3,20}$/.test(username)) {
            errEl.textContent = '用户名需为 3-20 位字母、数字或下划线';
            return;
        }
        if (!nickname || nickname.length > 16) {
            errEl.textContent = '昵称长度需为 1-16 个字符';
            return;
        }
        if (password.length < 6 || password.length > 32) {
            errEl.textContent = '密码长度需为 6-32 位';
            return;
        }
        if (password !== password2) {
            errEl.textContent = '两次输入的密码不一致';
            return;
        }
        const btn = e.target.querySelector('button[type="submit"]');
        btn.disabled = true;
        btn.textContent = '注册中…';
        try {
            const data = await api('/api/auth/register', {
                method: 'POST',
                body: { username, nickname, password }
            });
            onAuthSuccess(data);
        } catch (err) {
            errEl.textContent = err.message;
        } finally {
            btn.disabled = false;
            btn.textContent = '注册并登录';
        }
    }

    function onAuthSuccess(data) {
        state.token = data.token;
        state.user = data.user;
        localStorage.setItem('linkchat_token', data.token);
        enterApp();
    }

    function enterApp() {
        state.loggedIn = true;
        state.wsEverOpened = false;
        state.friends = [];
        state.requests = [];
        state.groups = [];
        state.onlineIds = new Set();
        state.onlineUsers = [];
        state.conversations.clear();
        state.activeConvKey = null;
        state.panel = 'messages';
        state.lastPanel = 'messages';

        $('#auth-view').classList.add('hidden');
        $('#app-view').classList.remove('hidden');
        $('#app-view').classList.remove('chat-open');

        const meName = state.user.nickname;
        $('#me-nickname').textContent = meName;
        const meAvatar = $('#me-avatar');
        meAvatar.textContent = firstChar(meName);
        meAvatar.setAttribute('style', avatarStyle(meName));

        closeChat();
        switchPanel('messages');
        renderConvList();
        connectWS();
        refreshAll();
    }

    function logout() {
        if (!confirm('确定要退出登录吗？')) return;
        const token = state.token;
        state.loggedIn = false;
        if (state.ws) {
            try { state.ws.close(); } catch (e) { /* ignore */ }
        }
        clearTimeout(state.wsRetryTimer);
        stopHeartbeat();
        localStorage.removeItem('linkchat_token');
        fetch('/api/auth/logout', {
            method: 'POST',
            headers: { 'Authorization': 'Bearer ' + token }
        }).finally(() => location.reload());
    }

    function handleSessionExpired() {
        if (!state.loggedIn) return;
        state.loggedIn = false;
        toast('登录已失效，请重新登录');
        if (state.ws) {
            try { state.ws.close(); } catch (e) { /* ignore */ }
        }
        localStorage.removeItem('linkchat_token');
        setTimeout(() => location.reload(), 900);
    }

    // ============================================================
    // WebSocket
    // ============================================================
    function connectWS() {
        if (!state.token) return;
        if (state.ws && (state.ws.readyState === WebSocket.OPEN || state.ws.readyState === WebSocket.CONNECTING)) {
            return;
        }
        const proto = location.protocol === 'https:' ? 'wss://' : 'ws://';
        const ws = new WebSocket(`${proto}${location.host}/ws?token=${encodeURIComponent(state.token)}`);
        state.ws = ws;

        ws.onopen = () => {
            state.wsConnected = true;
            updateWsStatus();
            startHeartbeat();
            if (state.wsEverOpened) {
                // 断线重连成功：重新同步一遍数据
                toast('🔗 连接已恢复');
                refreshAll();
            }
            state.wsEverOpened = true;
        };

        ws.onmessage = (ev) => {
            let data;
            try { data = JSON.parse(ev.data); } catch (e) { return; }
            handleWsMessage(data);
        };

        ws.onclose = () => {
            state.wsConnected = false;
            updateWsStatus();
            stopHeartbeat();
            if (state.loggedIn && state.ws === ws) {
                clearTimeout(state.wsRetryTimer);
                state.wsRetryTimer = setTimeout(connectWS, 3000);
            }
        };

        ws.onerror = () => {
            try { ws.close(); } catch (e) { /* ignore */ }
        };
    }

    function updateWsStatus() {
        const dot = $('#ws-dot');
        const text = $('#ws-status-text');
        if (!dot || !text) return;
        dot.className = 'status-dot ' + (state.wsConnected ? 'on' : 'off');
        text.textContent = state.wsConnected ? '在线' : '连接中…';
    }

    function startHeartbeat() {
        stopHeartbeat();
        state.heartbeatTimer = setInterval(() => {
            if (state.ws && state.ws.readyState === WebSocket.OPEN) {
                state.ws.send(JSON.stringify({ action: 'ping' }));
            }
        }, 25000);
    }

    function stopHeartbeat() {
        if (state.heartbeatTimer) {
            clearInterval(state.heartbeatTimer);
            state.heartbeatTimer = null;
        }
    }

    function handleWsMessage(data) {
        switch (data.type) {
            case 'message':
                onIncomingMessage(data.message);
                break;
            case 'ack':
                onAck(data);
                break;
            case 'presence':
                onPresence(data.online || []);
                break;
            case 'friend_request':
                toast(`👋 ${(data.from && data.from.nickname) || '有人'} 请求添加你为好友`);
                refreshRequests();
                break;
            case 'friend_accepted':
                toast(`🎉 你和 ${(data.by && data.by.nickname) || '对方'} 已成为好友`);
                refreshFriends();
                refreshRequests();
                break;
            case 'friends_changed':
                refreshFriends();
                refreshRequests();
                break;
            case 'groups_changed':
                refreshGroups();
                break;
            case 'error':
                onWsError(data);
                break;
            case 'pong':
                break;
            default:
                break;
        }
    }

    function onWsError(data) {
        if (data.tempId) {
            const pending = state.msgPendingMap.get(data.tempId);
            if (pending) {
                const conv = state.conversations.get(pending.convKey);
                const msg = conv && conv.messages.find((m) => m.tempId === data.tempId);
                if (msg) {
                    msg.pending = false;
                    msg.failed = true;
                    if (conv.key === state.activeConvKey) renderMessages();
                }
                state.msgPendingMap.delete(data.tempId);
            }
        }
        toast('⚠️ ' + (data.message || '消息发送失败'));
    }

    function onAck(data) {
        const pending = state.msgPendingMap.get(data.tempId);
        if (!pending) return;
        state.msgPendingMap.delete(data.tempId);
        const conv = state.conversations.get(pending.convKey);
        if (!conv) return;
        const idx = conv.messages.findIndex((m) => m.tempId === data.tempId);
        if (idx >= 0) {
            conv.messages[idx] = data.message;
        }
        updateConvPreviewFromMessages(conv);
        if (conv.key === state.activeConvKey) renderMessages();
        renderConvList();
    }

    function onIncomingMessage(m) {
        const isPrivate = m.type === 'PRIVATE';
        const isMine = m.senderId === state.user.id;
        let convKey;
        let targetId;
        if (isPrivate) {
            targetId = isMine ? m.targetId : m.senderId;
            convKey = 'private:' + targetId;
        } else {
            targetId = m.targetId;
            convKey = 'group:' + targetId;
        }

        let conv = state.conversations.get(convKey);
        if (!conv) {
            const friend = state.friends.find((f) => f.id === targetId);
            const group = state.groups.find((g) => g.id === targetId);
            conv = createConversation({
                key: convKey,
                type: isPrivate ? 'private' : 'group',
                targetId: targetId,
                name: isPrivate
                    ? (friend ? friend.nickname : (isMine ? '好友' : m.senderNickname))
                    : (group ? group.name : '群聊 ' + targetId),
                username: isPrivate && friend ? friend.username : '',
                loaded: false
            });
            if (!isPrivate && !group) {
                refreshGroups();
            }
        }
        if (!conv.messages.some((x) => x.id === m.id)) {
            conv.messages.push(m);
        }
        conv.lastMessage = m.content;
        conv.lastTime = m.createdAt;
        conv.lastSenderName = m.senderNickname;

        if (convKey !== state.activeConvKey) {
            conv.unread = (conv.unread || 0) + 1;
        }
        renderConvList();
        updateNavBadges();
        if (convKey === state.activeConvKey) {
            renderMessages();
            scrollToBottom();
        }
    }

    function onPresence(ids) {
        state.onlineIds = new Set(ids);
        renderFriends();
        renderGroups();
        renderOnlineList();
        const conv = state.conversations.get(state.activeConvKey);
        if (conv) renderChatHeader(conv);
        if (state.groupInfoId && !$('#modal-group-info').classList.contains('hidden')) {
            renderGroupInfo(state.groupInfoId);
        }
        refreshOnline();
    }

    // ============================================================
    // 数据刷新
    // ============================================================
    async function refreshAll() {
        await Promise.allSettled([refreshFriends(), refreshRequests(), refreshGroups(), refreshOnline()]);
        renderAll();
    }

    async function refreshFriends() {
        try {
            state.friends = await api('/api/friends');
            for (const f of state.friends) {
                if (f.online) state.onlineIds.add(f.id);
            }
            renderFriends();
            renderOnlineList();
        } catch (e) { /* 静默失败，等待下次重连刷新 */ }
    }

    async function refreshRequests() {
        try {
            state.requests = await api('/api/friends/requests');
            renderRequests();
            updateNavBadges();
        } catch (e) { /* ignore */ }
    }

    async function refreshGroups() {
        try {
            state.groups = await api('/api/groups');
            // 同步会话中的群名称
            for (const conv of state.conversations.values()) {
                if (conv.type === 'group') {
                    const g = state.groups.find((x) => x.id === conv.targetId);
                    if (g) conv.name = g.name;
                }
            }
            renderGroups();
            renderConvList();
            const active = state.conversations.get(state.activeConvKey);
            if (active && active.type === 'group') renderChatHeader(active);
            if (state.groupInfoId && !$('#modal-group-info').classList.contains('hidden')) {
                const exists = state.groups.some((g) => g.id === state.groupInfoId);
                if (exists) renderGroupInfo(state.groupInfoId);
                else closeModal('#modal-group-info');
            }
        } catch (e) { /* ignore */ }
    }

    async function refreshOnline() {
        try {
            state.onlineUsers = await api('/api/users/online');
            renderOnlineList();
        } catch (e) { /* ignore */ }
    }

    function renderAll() {
        renderConvList();
        renderFriends();
        renderRequests();
        renderGroups();
        renderOnlineList();
        updateNavBadges();
    }

    // ============================================================
    // 面板切换 & 侧栏
    // ============================================================
    function switchPanel(panel) {
        state.panel = panel;
        $$('.nav-btn').forEach((b) => b.classList.toggle('active', b.dataset.panel === panel));
        $$('.side-panel').forEach((p) => p.classList.add('hidden'));
        const el = $(panel === 'search' ? '#panel-search' : `#panel-${panel}`);
        if (el) el.classList.remove('hidden');

        if (panel === 'messages') renderConvList();
        if (panel === 'contacts') renderContactsPanel();
        if (panel === 'groups') renderGroups();
        if (panel === 'online') renderOnlineList();
    }

    function renderContactsPanel() {
        $$('.seg-btn').forEach((b) => b.classList.toggle('active', b.dataset.tab === state.contactsTab));
        $('#contacts-friends').classList.toggle('hidden', state.contactsTab !== 'friends');
        $('#contacts-requests').classList.toggle('hidden', state.contactsTab !== 'requests');
        renderFriends();
        renderRequests();
    }

    function setBadge(sel, count) {
        const el = $(sel);
        if (!el) return;
        if (count > 0) {
            el.textContent = count > 99 ? '99+' : String(count);
            el.classList.remove('hidden');
        } else {
            el.textContent = '';
            el.classList.add('hidden');
        }
    }

    function updateNavBadges() {
        let totalUnread = 0;
        for (const c of state.conversations.values()) totalUnread += (c.unread || 0);
        setBadge('#nav-badge-messages', totalUnread);
        setBadge('#nav-badge-contacts', state.requests.length);
    }

    // ---------------- 会话列表 ----------------
    function createConversation(def) {
        const conv = {
            unread: 0,
            messages: [],
            lastMessage: '',
            lastTime: null,
            lastSenderName: '',
            loaded: false,
            ...def
        };
        state.conversations.set(conv.key, conv);
        return conv;
    }

    function sortedConversations() {
        return [...state.conversations.values()].sort((a, b) => {
            const ta = a.lastTime ? new Date(a.lastTime).getTime() : 0;
            const tb = b.lastTime ? new Date(b.lastTime).getTime() : 0;
            return tb - ta;
        });
    }

    function renderConvList() {
        const list = $('#conv-list');
        if (!list) return;
        const convs = sortedConversations();
        if (!convs.length) {
            list.innerHTML = `<div class="side-empty">还没有会话<br><small>去「联系人」找好友聊聊，或搜索框添加新朋友</small></div>`;
            return;
        }
        list.innerHTML = convs.map((c) => {
            const active = c.key === state.activeConvKey;
            const isGroup = c.type === 'group';
            let preview = '暂无消息';
            if (c.lastMessage) {
                preview = isGroup && c.lastSenderName ? `${c.lastSenderName}: ${c.lastMessage}` : c.lastMessage;
            }
            const unread = c.unread > 0
                ? `<span class="unread-badge">${c.unread > 99 ? '99+' : c.unread}</span>` : '';
            return `
                <div class="conv-item ${active ? 'active' : ''}" data-conv="${esc(c.key)}">
                    ${avatarHtml(c.name, isGroup ? 'group-avatar' : '')}
                    <div class="conv-main">
                        <div class="conv-top">
                            <span class="conv-name">${esc(c.name)}</span>
                            <span class="conv-time">${c.lastTime ? esc(fmtTime(c.lastTime)) : ''}</span>
                        </div>
                        <div class="conv-bottom">
                            <span class="conv-preview">${esc(preview)}</span>
                            ${unread}
                        </div>
                    </div>
                </div>`;
        }).join('');
    }

    function updateConvPreviewFromMessages(conv) {
        const last = conv.messages[conv.messages.length - 1];
        if (last) {
            conv.lastMessage = last.content;
            conv.lastTime = last.createdAt;
            conv.lastSenderName = last.senderNickname;
        }
    }

    // ---------------- 打开会话 & 渲染消息 ----------------
    async function openConversation(key) {
        const conv = state.conversations.get(key);
        if (!conv) return;
        state.activeConvKey = key;
        conv.unread = 0;

        $('#app-view').classList.add('chat-open');
        $('#chat-empty').classList.add('hidden');
        $('#chat-main').classList.remove('hidden');

        renderChatHeader(conv);
        renderMessages();
        scrollToBottom();
        renderConvList();
        updateNavBadges();
        setTimeout(() => { const input = $('#msg-input'); if (input) input.focus(); }, 30);

        if (!conv.loaded) {
            try {
                const type = conv.type === 'private' ? 'PRIVATE' : 'GROUP';
                const history = await api(`/api/messages?type=${type}&targetId=${conv.targetId}`);
                mergeHistory(conv, history || []);
                conv.loaded = true;
                if (state.activeConvKey === key) {
                    renderMessages();
                    scrollToBottom();
                }
                updateConvPreviewFromMessages(conv);
                renderConvList();
            } catch (e) {
                toast('⚠️ ' + e.message);
            }
        }
    }

    function mergeHistory(conv, history) {
        const byId = new Map();
        for (const m of history) byId.set(m.id, m);
        for (const m of conv.messages) {
            if (m.id != null && !byId.has(m.id)) byId.set(m.id, m);
        }
        const merged = [...byId.values()].sort((a, b) => (a.id || 0) - (b.id || 0));
        const localOnly = conv.messages.filter((m) => m.id == null);
        conv.messages = merged.concat(localOnly);
    }

    function closeChat() {
        state.activeConvKey = null;
        $('#app-view').classList.remove('chat-open');
        $('#chat-main').classList.add('hidden');
        $('#chat-empty').classList.remove('hidden');
    }

    function getGroup(id) {
        return state.groups.find((g) => g.id === id);
    }

    function renderChatHeader(conv) {
        const av = $('#chat-avatar');
        av.textContent = firstChar(conv.name);
        av.setAttribute('style', avatarStyle(conv.name));
        av.classList.toggle('group-avatar', conv.type === 'group');

        $('#chat-title').textContent = conv.name;

        if (conv.type === 'group') {
            const g = getGroup(conv.targetId);
            if (g) {
                const onlineCount = g.members.filter((m) => state.onlineIds.has(m.id)).length;
                $('#chat-subtitle').textContent = `${g.members.length} 位成员 · ${onlineCount} 人在线`;
            } else {
                $('#chat-subtitle').textContent = '群聊';
            }
            $('#chat-actions').innerHTML = `<button class="btn btn-ghost btn-sm" id="btn-group-info">👥 群信息</button>`;
            $('#btn-group-info').onclick = () => openGroupInfo(conv.targetId);
        } else {
            const online = state.onlineIds.has(conv.targetId);
            const username = conv.username ? `@${conv.username} · ` : '';
            $('#chat-subtitle').textContent = `${username}${online ? '🟢 在线' : '⚪ 离线'}`;
            $('#chat-actions').innerHTML = `<button class="btn btn-ghost btn-sm" id="btn-remove-friend" title="删除好友">🗑 删除好友</button>`;
            $('#btn-remove-friend').onclick = () => removeFriend(conv.targetId);
        }
    }

    function renderMessages() {
        const list = $('#msg-list');
        const conv = state.conversations.get(state.activeConvKey);
        if (!conv) {
            list.innerHTML = '';
            return;
        }
        const isGroup = conv.type === 'group';
        let html = '';
        let lastTs = 0;

        for (const m of conv.messages) {
            const ts = toDate(m.createdAt).getTime();
            if (!lastTs || ts - lastTs > 5 * 60 * 1000) {
                html += `<div class="time-sep"><span>${esc(fmtTime(m.createdAt))}</span></div>`;
                lastTs = ts;
            }
            const mine = m.senderId === state.user.id;
            const cls = ['msg-row', mine ? 'mine' : 'other'];
            if (m.pending) cls.push('pending');
            if (m.failed) cls.push('failed');

            const avatarName = isGroup
                ? (mine ? state.user.nickname : (m.senderNickname || '?'))
                : (mine ? state.user.nickname : conv.name);
            const attrs = [];
            if (m.tempId) attrs.push(`data-temp="${esc(m.tempId)}"`);
            if (m.id != null) attrs.push(`data-msg-id="${m.id}"`);

            html += `
                <div class="${cls.join(' ')}" ${attrs.join(' ')}>
                    ${avatarHtml(avatarName, 'sm')}
                    <div class="msg-col">
                        ${isGroup && !mine ? `<div class="msg-sender">${esc(m.senderNickname || '')}</div>` : ''}
                        <div class="msg-bubble">${esc(m.content)}</div>
                        ${m.failed ? '<div class="msg-failed-tip">发送失败</div>' : ''}
                    </div>
                </div>`;
        }
        list.innerHTML = html || `<div class="msg-empty">还没有消息，打个招呼吧 👋</div>`;
    }

    function scrollToBottom() {
        const list = $('#msg-list');
        if (list) list.scrollTop = list.scrollHeight;
    }

    function autoResizeInput() {
        const el = $('#msg-input');
        if (!el) return;
        el.style.height = 'auto';
        el.style.height = Math.min(el.scrollHeight, 150) + 'px';
    }

    function sendMessage() {
        const input = $('#msg-input');
        const text = input.value.trim();
        if (!text) return;
        const conv = state.conversations.get(state.activeConvKey);
        if (!conv) return;
        if (!state.ws || state.ws.readyState !== WebSocket.OPEN) {
            toast('⚠️ 连接已断开，正在重连，请稍后重试');
            connectWS();
            return;
        }
        const tempId = 't_' + Date.now() + '_' + Math.random().toString(36).slice(2, 8);
        const msg = {
            id: null,
            tempId: tempId,
            type: conv.type === 'private' ? 'PRIVATE' : 'GROUP',
            senderId: state.user.id,
            senderNickname: state.user.nickname,
            targetId: conv.targetId,
            content: text,
            createdAt: new Date().toISOString(),
            pending: true,
            failed: false
        };
        conv.messages.push(msg);
        conv.lastMessage = text;
        conv.lastTime = msg.createdAt;
        conv.lastSenderName = state.user.nickname;
        state.msgPendingMap.set(tempId, { convKey: conv.key, msg: msg });

        const payload = conv.type === 'private'
            ? { action: 'private', to: conv.targetId, content: text, tempId: tempId }
            : { action: 'group', groupId: conv.targetId, content: text, tempId: tempId };
        state.ws.send(JSON.stringify(payload));

        input.value = '';
        autoResizeInput();
        renderMessages();
        scrollToBottom();
        renderConvList();
    }

    // ---------------- 好友聊天 ----------------
    function startPrivateChat(friendId) {
        const friend = state.friends.find((f) => f.id === friendId);
        if (!friend) {
            toast('对方还不是你的好友');
            return;
        }
        const key = 'private:' + friendId;
        const existing = state.conversations.get(key);
        if (existing) {
            existing.name = friend.nickname;
            existing.username = friend.username;
        } else {
            createConversation({
                key: key,
                type: 'private',
                targetId: friendId,
                name: friend.nickname,
                username: friend.username,
                loaded: false
            });
        }
        openConversation(key);
    }

    async function removeFriend(friendId) {
        const friend = state.friends.find((f) => f.id === friendId);
        if (!confirm(`确定要删除好友「${friend ? friend.nickname : ''}」吗？`)) return;
        try {
            await api('/api/friends/' + friendId, { method: 'DELETE' });
            toast('已删除好友');
            await refreshFriends();
            const key = 'private:' + friendId;
            state.conversations.delete(key);
            if (state.activeConvKey === key) closeChat();
            renderConvList();
        } catch (e) {
            toast('⚠️ ' + e.message);
        }
    }

    // ---------------- 联系人面板 ----------------
    function renderFriends() {
        const list = $('#contacts-friends');
        if (!list) return;
        $('#friend-count').textContent = String(state.friends.length);
        if (!state.friends.length) {
            list.innerHTML = `<div class="side-empty">还没有好友<br><small>用上方搜索框查找用户并添加好友</small></div>`;
            return;
        }
        list.innerHTML = state.friends.map((f) => {
            const online = state.onlineIds.has(f.id);
            return `
                <div class="contact-item" data-friend-id="${f.id}">
                    ${avatarHtml(f.nickname, 'sm')}
                    <div class="contact-main">
                        <div class="contact-name">${esc(f.nickname)}</div>
                        <div class="contact-sub">@${esc(f.username)}</div>
                    </div>
                    <span class="presence-text ${online ? 'on' : 'off'}">${online ? '在线' : '离线'}</span>
                </div>`;
        }).join('');
    }

    function renderRequests() {
        const list = $('#contacts-requests');
        if (!list) return;
        setBadge('#req-count', state.requests.length);
        if (!state.requests.length) {
            list.innerHTML = `<div class="side-empty">暂无新的好友申请</div>`;
            return;
        }
        list.innerHTML = state.requests.map((r) => `
            <div class="request-item">
                ${avatarHtml(r.from.nickname, 'sm')}
                <div class="contact-main">
                    <div class="contact-name">${esc(r.from.nickname)}<span class="contact-sub-inline">@${esc(r.from.username)}</span></div>
                    <div class="contact-sub">请求加你为好友 · ${esc(fmtTime(r.createdAt))}</div>
                </div>
                <div class="req-actions">
                    <button class="btn btn-accept" data-accept="${r.id}">接受</button>
                    <button class="btn btn-reject" data-reject="${r.id}">拒绝</button>
                </div>
            </div>`).join('');
    }

    // ---------------- 搜索用户 ----------------
    async function runSearch() {
        const kw = $('#global-search-input').value.trim();
        if (!kw) {
            if (state.panel === 'search') switchPanel(state.lastPanel || 'messages');
            return;
        }
        try {
            state.searchResults = await api('/api/users/search?keyword=' + encodeURIComponent(kw));
            if (state.panel !== 'search') {
                state.lastPanel = state.panel;
                switchPanel('search');
            }
            renderSearchResults();
        } catch (e) {
            toast('⚠️ ' + e.message);
        }
    }

    function renderSearchResults() {
        const list = $('#search-list');
        if (!list) return;
        if (!state.searchResults.length) {
            list.innerHTML = `<div class="side-empty">没有找到匹配的用户<br><small>换个关键词试试</small></div>`;
            return;
        }
        list.innerHTML = state.searchResults.map((u) => {
            let action;
            switch (u.relation) {
                case 'friend':
                    action = `<span class="rel-tag friend">已是好友</span>`;
                    break;
                case 'pending_out':
                    action = `<span class="rel-tag pending">已申请</span>`;
                    break;
                case 'pending_in':
                    action = `<button class="btn btn-accept btn-xs" data-search-accept="${u.id}">接受申请</button>`;
                    break;
                default:
                    action = `<button class="btn btn-add btn-xs" data-search-add="${u.id}">＋ 添加</button>`;
            }
            return `
                <div class="contact-item search-item">
                    ${avatarHtml(u.nickname, 'sm')}
                    <div class="contact-main">
                        <div class="contact-name">${esc(u.nickname)}</div>
                        <div class="contact-sub">@${esc(u.username)}</div>
                    </div>
                    ${action}
                </div>`;
        }).join('');
    }

    async function addFriendById(userId) {
        try {
            const res = await api('/api/friends/requests', { method: 'POST', body: { userId } });
            if (res && res.status === 'ACCEPTED') {
                toast('🎉 对方之前已申请加你，你们已成为好友');
                await refreshFriends();
            } else {
                toast('📨 好友申请已发送，等待对方验证');
            }
            await refreshRequests();
            await refreshFriends();
            await runSearch();
        } catch (e) {
            toast('⚠️ ' + e.message);
        }
    }

    async function acceptFriendFromSearch(userId) {
        try {
            await refreshRequests();
            const req = state.requests.find((r) => r.from.id === userId);
            if (!req) {
                toast('该申请可能已处理，请重试');
                await runSearch();
                return;
            }
            await api(`/api/friends/requests/${req.id}/accept`, { method: 'POST' });
            toast('✅ 已添加为好友');
            await Promise.all([refreshFriends(), refreshRequests()]);
            await runSearch();
        } catch (e) {
            toast('⚠️ ' + e.message);
        }
    }

    // ---------------- 群聊 ----------------
    function renderGroups() {
        const list = $('#group-list');
        if (!list) return;
        if (!state.groups.length) {
            list.innerHTML = `<div class="side-empty">还没有群聊<br><small>点击上方按钮，拉上好友建个群吧</small></div>`;
            return;
        }
        list.innerHTML = state.groups.map((g) => {
            const onlineCount = g.members.filter((m) => state.onlineIds.has(m.id)).length;
            return `
                <div class="contact-item" data-group-id="${g.id}">
                    ${avatarHtml(g.name, 'sm group-avatar')}
                    <div class="contact-main">
                        <div class="contact-name">${esc(g.name)}</div>
                        <div class="contact-sub">${g.members.length} 位成员 · ${onlineCount} 人在线</div>
                    </div>
                </div>`;
        }).join('');
    }

    function startGroupChat(groupId) {
        const g = getGroup(groupId);
        if (!g) {
            toast('群聊不存在');
            return;
        }
        const key = 'group:' + groupId;
        const existing = state.conversations.get(key);
        if (existing) {
            existing.name = g.name;
        } else {
            createConversation({
                key: key,
                type: 'group',
                targetId: groupId,
                name: g.name,
                loaded: false
            });
        }
        openConversation(key);
    }

    function openCreateGroupModal() {
        const picker = $('#group-friend-picker');
        if (!state.friends.length) {
            picker.innerHTML = `<div class="pick-empty">还没有好友，先去添加好友吧</div>`;
        } else {
            picker.innerHTML = state.friends.map((f) => `
                <label class="pick-item">
                    <input type="checkbox" value="${f.id}">
                    ${avatarHtml(f.nickname, 'xs')}
                    <span class="pick-name">${esc(f.nickname)}</span>
                    <span class="pick-username">@${esc(f.username)}</span>
                </label>`).join('');
        }
        $('#new-group-name').value = '';
        openModal('#modal-create-group');
        setTimeout(() => $('#new-group-name').focus(), 60);
    }

    async function confirmCreateGroup() {
        const name = $('#new-group-name').value.trim();
        if (!name) {
            toast('请填写群名称');
            return;
        }
        const memberIds = $$('#group-friend-picker input:checked').map((i) => Number(i.value));
        const btn = $('#btn-create-group-confirm');
        btn.disabled = true;
        try {
            const g = await api('/api/groups', { method: 'POST', body: { name, memberIds } });
            closeModal('#modal-create-group');
            await refreshGroups();
            toast(`🏘️ 群聊「${g.name}」创建成功`);
            startGroupChat(g.id);
        } catch (e) {
            toast('⚠️ ' + e.message);
        } finally {
            btn.disabled = false;
        }
    }

    function openGroupInfo(groupId) {
        state.groupInfoId = groupId;
        renderGroupInfo(groupId);
        openModal('#modal-group-info');
    }

    function renderGroupInfo(groupId) {
        const g = getGroup(groupId);
        if (!g) return;
        $('#group-info-title').textContent = `群聊信息 · ${g.name}`;
        $('#group-info-count').textContent = `（${g.members.length} 人）`;
        const memberIds = new Set(g.members.map((m) => m.id));

        $('#group-member-list').innerHTML = g.members.map((m) => {
            const online = state.onlineIds.has(m.id);
            return `
                <div class="member-item">
                    ${avatarHtml(m.nickname, 'xs')}
                    <span class="member-name">${esc(m.nickname)}${m.id === state.user.id ? '（我）' : ''}</span>
                    ${m.id === g.ownerId ? '<span class="owner-tag">群主</span>' : ''}
                    <span class="presence-dot ${online ? 'on' : ''}" title="${online ? '在线' : '离线'}"></span>
                </div>`;
        }).join('');

        const candidates = state.friends.filter((f) => !memberIds.has(f.id));
        const picker = $('#group-invite-picker');
        if (!candidates.length) {
            picker.innerHTML = `<div class="pick-empty">没有可邀请的好友了</div>`;
        } else {
            picker.innerHTML = candidates.map((f) => `
                <label class="pick-item">
                    <input type="checkbox" value="${f.id}">
                    ${avatarHtml(f.nickname, 'xs')}
                    <span class="pick-name">${esc(f.nickname)}</span>
                    <span class="pick-username">@${esc(f.username)}</span>
                </label>`).join('');
        }
    }

    async function confirmInvite() {
        const groupId = state.groupInfoId;
        if (!groupId) return;
        const userIds = $$('#group-invite-picker input:checked').map((i) => Number(i.value));
        if (!userIds.length) {
            toast('请先勾选要邀请的好友');
            return;
        }
        try {
            await api(`/api/groups/${groupId}/members`, { method: 'POST', body: { userIds } });
            await refreshGroups();
            renderGroupInfo(groupId);
            toast('✅ 已邀请好友加入群聊');
        } catch (e) {
            toast('⚠️ ' + e.message);
        }
    }

    async function leaveCurrentGroup() {
        const groupId = state.groupInfoId;
        if (!groupId) return;
        const g = getGroup(groupId);
        if (!confirm(`确定要退出群聊「${g ? g.name : ''}」吗？`)) return;
        try {
            await api(`/api/groups/${groupId}/leave`, { method: 'POST' });
            closeModal('#modal-group-info');
            state.groupInfoId = null;
            await refreshGroups();
            const key = 'group:' + groupId;
            state.conversations.delete(key);
            if (state.activeConvKey === key) closeChat();
            renderConvList();
            toast('已退出群聊');
        } catch (e) {
            toast('⚠️ ' + e.message);
        }
    }

    // ---------------- 在线用户 ----------------
    function renderOnlineList() {
        const list = $('#online-list');
        if (!list) return;
        const users = (state.onlineUsers || []).filter((u) => state.onlineIds.has(u.id));
        $('#online-count').textContent = String(users.length);
        if (!users.length) {
            list.innerHTML = `<div class="side-empty">当前没有人在线</div>`;
            return;
        }
        list.innerHTML = users.map((u) => {
            const isMe = u.id === state.user.id;
            return `
                <div class="contact-item" data-online-id="${u.id}">
                    ${avatarHtml(u.nickname, 'sm')}
                    <div class="contact-main">
                        <div class="contact-name">${esc(u.nickname)}${isMe ? ' <span class="me-tag">我</span>' : ''}</div>
                        <div class="contact-sub">@${esc(u.username)}</div>
                    </div>
                    <span class="presence-text on">在线</span>
                </div>`;
        }).join('');
    }

    // ---------------- 弹窗 ----------------
    function openModal(sel) {
        $(sel).classList.remove('hidden');
    }

    function closeModal(sel) {
        $(sel).classList.add('hidden');
    }

    // ============================================================
    // 事件绑定
    // ============================================================
    function bindAppEvents() {
        // 导航
        $$('.nav-btn').forEach((btn) => {
            btn.addEventListener('click', () => switchPanel(btn.dataset.panel));
        });

        // 退出登录
        $('#logout-btn').addEventListener('click', logout);

        // 搜索
        const searchInput = $('#global-search-input');
        searchInput.addEventListener('keydown', (e) => {
            if (e.key === 'Enter') {
                e.preventDefault();
                runSearch();
            }
        });
        searchInput.addEventListener('input', () => {
            if (!searchInput.value.trim() && state.panel === 'search') {
                switchPanel(state.lastPanel || 'messages');
            }
        });
        $('#btn-close-search').addEventListener('click', () => {
            switchPanel(state.lastPanel || 'messages');
        });

        // 会话列表点击
        $('#conv-list').addEventListener('click', (e) => {
            const item = e.target.closest('[data-conv]');
            if (item) openConversation(item.dataset.conv);
        });

        // 联系人：好友列表点击
        $('#contacts-friends').addEventListener('click', (e) => {
            const item = e.target.closest('[data-friend-id]');
            if (item) startPrivateChat(Number(item.dataset.friendId));
        });

        // 联系人：好友申请 接受/拒绝
        $('#contacts-requests').addEventListener('click', async (e) => {
            const acceptBtn = e.target.closest('[data-accept]');
            const rejectBtn = e.target.closest('[data-reject]');
            try {
                if (acceptBtn) {
                    await api(`/api/friends/requests/${acceptBtn.dataset.accept}/accept`, { method: 'POST' });
                    toast('✅ 已添加为好友');
                    await Promise.all([refreshFriends(), refreshRequests()]);
                } else if (rejectBtn) {
                    await api(`/api/friends/requests/${rejectBtn.dataset.reject}/reject`, { method: 'POST' });
                    await refreshRequests();
                }
            } catch (err) {
                toast('⚠️ ' + err.message);
            }
        });

        // 联系人分段 tab
        $$('.seg-btn').forEach((btn) => {
            btn.addEventListener('click', () => {
                state.contactsTab = btn.dataset.tab;
                renderContactsPanel();
            });
        });

        // 群聊列表点击
        $('#group-list').addEventListener('click', (e) => {
            const item = e.target.closest('[data-group-id]');
            if (item) startGroupChat(Number(item.dataset.groupId));
        });

        // 在线列表点击
        $('#online-list').addEventListener('click', (e) => {
            const item = e.target.closest('[data-online-id]');
            if (!item) return;
            const userId = Number(item.dataset.onlineId);
            if (userId === state.user.id) return;
            if (state.friends.some((f) => f.id === userId)) {
                startPrivateChat(userId);
            } else {
                toast('对方不是你的好友，可在搜索框搜索后添加');
            }
        });

        // 搜索结果操作
        $('#search-list').addEventListener('click', (e) => {
            const addBtn = e.target.closest('[data-search-add]');
            const acceptBtn = e.target.closest('[data-search-accept]');
            if (addBtn) addFriendById(Number(addBtn.dataset.searchAdd));
            if (acceptBtn) acceptFriendFromSearch(Number(acceptBtn.dataset.searchAccept));
        });

        // 群聊相关
        $('#btn-new-group').addEventListener('click', openCreateGroupModal);
        $('#btn-create-group-confirm').addEventListener('click', confirmCreateGroup);
        $('#btn-invite-confirm').addEventListener('click', confirmInvite);
        $('#btn-leave-group').addEventListener('click', leaveCurrentGroup);

        // 弹窗关闭
        $$('.modal-close').forEach((btn) => {
            btn.addEventListener('click', () => {
                const backdrop = btn.closest('.modal-backdrop');
                if (backdrop) backdrop.classList.add('hidden');
            });
        });
        $$('.modal-backdrop').forEach((backdrop) => {
            backdrop.addEventListener('mousedown', (e) => {
                if (e.target === backdrop) backdrop.classList.add('hidden');
            });
        });
        document.addEventListener('keydown', (e) => {
            if (e.key === 'Escape') {
                $$('.modal-backdrop').forEach((b) => b.classList.add('hidden'));
            }
        });

        // 发送消息
        $('#btn-send').addEventListener('click', sendMessage);
        const msgInput = $('#msg-input');
        msgInput.addEventListener('input', autoResizeInput);
        msgInput.addEventListener('keydown', (e) => {
            if (e.key === 'Enter' && !e.shiftKey && !e.isComposing && e.keyCode !== 229) {
                e.preventDefault();
                sendMessage();
            }
        });

        // 移动端返回按钮
        $('#back-btn').addEventListener('click', closeChat);
    }
})();