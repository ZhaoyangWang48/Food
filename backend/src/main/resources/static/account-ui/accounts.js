'use strict';
const el = id => document.getElementById(id);
const operations = document.body.dataset.mode === 'ops';
const statusNames = { PENDING: '历史待开通', ACTIVE: '已启用', DISABLED: '已停用' };
const actionNames = { REGISTER: '注册账号', ENABLE: '启用账号', DISABLE: '停用账号' };
const analysisNames = { READY: '成功', UNKNOWN: '未识别', FAILED: '失败', PENDING: '待处理', RUNNING: '进行中' };
const date = value => value == null ? '—' : new Date(value).toLocaleString('zh-CN');
let token = null;
let authVersion = 0;
let refreshVersion = 0;
let authInFlight = false;

function message(text) {
    el('message').textContent = text;
    el('message').hidden = !text;
}

async function api(path, method = 'GET', body) {
    const requestToken = token;
    const headers = { Accept: 'application/json' };
    if (requestToken) headers.Authorization = 'Bearer ' + requestToken;
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    const response = await fetch('/api/v1' + path, {
        method, headers, credentials: 'omit', cache: 'no-store',
        body: body === undefined ? undefined : JSON.stringify(body)
    });
    if (response.status === 204) return;
    const data = await response.json().catch(() => ({}));
    if (!response.ok) {
        if (response.status === 401 && requestToken && token === requestToken) signedOut();
        throw new Error(data.message || '操作未完成（' + response.status + '）');
    }
    return data;
}

function signedOut() {
    authVersion++;
    token = null;
    el('signed-in').hidden = true;
    el('auth').hidden = false;
    el('identity').textContent = '';
    if (operations) {
        for (const id of ['metrics', 'photo-summary', 'account-count', 'account-rows', 'audit-rows']) el(id).replaceChildren();
    }
}

async function signIn(result) {
    token = result.token;
    authVersion++;
    if (operations && result.account.role !== 'OPERATOR') {
        try { await api('/accounts/logout', 'POST'); } finally { signedOut(); }
        throw new Error('请使用运营管理员账号登录。');
    }
    el('auth').hidden = true;
    el('identity').textContent = '当前账号　' + result.account.username;
    el('signed-in').hidden = false;
    if (operations) await refresh();
}

function handle(id, event, action) {
    const element = el(id);
    element.addEventListener(event, async event => {
        event.preventDefault();
        const button = event.submitter || (element.tagName === 'BUTTON' ? element : null);
        if (button?.disabled) return;
        if (button) button.disabled = true;
        message('');
        try { await action(); }
        catch (error) { message(error.message || '操作未完成'); }
        finally { if (button) button.disabled = false; }
    });
}

function row(cells) {
    const tr = document.createElement('tr');
    for (const entry of cells) {
        const cell = document.createElement('td');
        if (entry instanceof Node) cell.append(entry);
        else cell.textContent = entry;
        tr.append(cell);
    }
    return tr;
}

async function refresh() {
    const request = ++refreshVersion;
    const version = authVersion;
    const query = encodeURIComponent(el('query').value.trim());
    const [items, audit, metrics] = await Promise.all([
        api('/ops/accounts?q=' + query), api('/ops/audit'), api('/ops/metrics')
    ]);
    if (version !== authVersion || request !== refreshVersion) return;
    el('metrics').replaceChildren(...[
        ['待开通', metrics.pendingAccounts], ['已启用', metrics.activeAccounts], ['已停用', metrics.disabledAccounts]
    ].map(([label, value]) => {
        const group = document.createElement('div');
        const dt = document.createElement('dt');
        const dd = document.createElement('dd');
        dt.textContent = label;
        dd.textContent = value;
        group.append(dt, dd);
        return group;
    }));
    const photos = Object.entries(metrics.photoResults).map(([key, count]) => (analysisNames[key] || key) + ' ' + count);
    el('photo-summary').textContent = '近 7 天保留的照片分析记录：' + (photos.join(' · ') || '暂无');
    el('account-count').textContent = items.length === 0 ? '没有匹配的账号。' : '显示 ' + items.length + ' 个账号，最多显示 100 个。';
    el('account-rows').replaceChildren(...items.map(item => {
        let action = '—';
        if (item.status !== 'PENDING') {
            const active = item.status !== 'ACTIVE';
            action = document.createElement('button');
            action.type = 'button';
            action.className = 'secondary';
            action.textContent = active ? '启用' : '停用';
            action.addEventListener('click', async () => {
                if (!active && !confirm('停用 ' + item.username + ' 并撤销当前会话？')) return;
                action.disabled = true;
                message('');
                try {
                    await api('/ops/accounts/' + item.id + '/status', 'PUT', { active });
                    await refresh();
                } catch (error) { message(error.message); }
                finally { action.disabled = false; }
            });
        }
        return row([item.username, statusNames[item.status] || item.status, date(item.lastLoginAt), action]);
    }));
    el('audit-rows').replaceChildren(...(audit.length ? audit.map(item =>
        row([date(item.at), item.actor, item.target, actionNames[item.action] || item.action])
    ) : [row(['—', '—', '—', '暂无记录'])]));
}

function authentication(action) {
    return async () => {
        if (authInFlight) return;
        authInFlight = true;
        try { await action(); }
        finally { authInFlight = false; }
    };
}

let registering = false;
if (!operations) handle('auth-toggle', 'click', () => {
    registering = !registering;
    el('auth-title').textContent = registering ? '注册新账号' : '登录';
    el('auth-submit').textContent = registering ? '注册并登录' : '登录';
    el('auth-toggle').textContent = registering ? '已有账号？返回登录' : '注册新账号';
    el('confirm-label').hidden = !registering;
    el('password').minLength = registering ? 12 : 0;
    el('password').autocomplete = registering ? 'new-password' : 'current-password';
    el('confirm-password').required = registering;
    el('password').value = '';
    el('confirm-password').value = '';
});
handle('login', 'submit', authentication(async () => {
    const password = el('password').value;
    if (!operations && registering && password !== el('confirm-password').value) throw new Error('两次输入的密码不一致。');
    el('password').value = '';
    if (!operations) el('confirm-password').value = '';
    const endpoint = !operations && registering ? '/accounts/register' : '/accounts/login';
    await signIn(await api(endpoint, 'POST', { username: el('username').value, password }));
}));
handle('logout', 'click', authentication(async () => {
    try { await api('/accounts/logout', 'POST'); } finally { signedOut(); }
}));
if (operations) {
    handle('refresh', 'click', refresh);
    handle('search', 'submit', refresh);
}
