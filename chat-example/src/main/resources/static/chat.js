"use strict";

const loading = document.querySelector("#loading");
const loginView = document.querySelector("#login-view");
const loginForm = document.querySelector("#login-form");
const employeeId = document.querySelector("#employee-id");
const employeeName = document.querySelector("#employee-name");
const loginButton = document.querySelector("#login-button");
const loginError = document.querySelector("#login-error");
const chatView = document.querySelector("#chat-view");
const currentName = document.querySelector("#current-name");
const currentId = document.querySelector("#current-id");
const logoutButton = document.querySelector("#logout-button");
const transcript = document.querySelector("#transcript");
const chatForm = document.querySelector("#chat-form");
const messageInput = document.querySelector("#message");
const sendButton = document.querySelector("#send-button");
const chatError = document.querySelector("#chat-error");
const replyStatus = document.querySelector("#reply-status");

let activeRequest = null;
let loggingOut = false;

async function request(path, { method = "GET", data, signal } = {}) {
    const options = { method, signal };
    if (data !== undefined) {
        options.headers = { "Content-Type": "application/json" };
        options.body = JSON.stringify(data);
    }
    const response = await fetch(path, options);
    if (!response.ok) {
        const body = await response.json().catch(() => ({}));
        const error = new Error(body.detail || "请求失败，请重试。");
        error.status = response.status;
        throw error;
    }
    return response.status === 204 ? undefined : response.json();
}

function showError(target, message = "") {
    target.textContent = message;
    target.hidden = !message;
}

function errorMessage(error) {
    return error.status ? error.message : "连接失败，请重试。";
}

function updateSendButton() {
    sendButton.disabled = activeRequest !== null || loggingOut;
}

function showLogin(message = "") {
    if (activeRequest) {
        activeRequest.abort();
        activeRequest = null;
    }
    loading.hidden = true;
    chatView.hidden = true;
    transcript.replaceChildren();
    currentName.textContent = "";
    currentId.textContent = "";
    replyStatus.textContent = "";
    messageInput.value = "";
    loginView.hidden = false;
    showError(loginError, message);
    updateSendButton();
    employeeId.focus();
}

function showChat(user) {
    loading.hidden = true;
    loginView.hidden = true;
    chatView.hidden = false;
    currentName.textContent = user.name;
    currentId.textContent = "工号 " + user.employeeId;
    showError(chatError);
    transcript.replaceChildren();
    addMessage("assistant", "你好，" + user.name + "！发一条消息开始对话。");
    messageInput.focus();
}

function scrollToLatest() {
    transcript.scrollTop = transcript.scrollHeight;
}

function addMessage(role, text) {
    const item = document.createElement("div");
    item.classList.add("message", role);
    const label = document.createElement("span");
    label.className = "message-label";
    label.textContent = role === "user" ? "你" : "助手";
    const bubble = document.createElement("p");
    bubble.className = "bubble";
    bubble.textContent = text;
    item.append(label, bubble);
    transcript.append(item);
    scrollToLatest();
    return { item, bubble };
}

async function typeReply(text, signal) {
    const { bubble } = addMessage("assistant", "");
    if (window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
        bubble.textContent = text;
        scrollToLatest();
        return;
    }
    bubble.classList.add("typing");
    bubble.setAttribute("aria-busy", "true");
    const output = document.createTextNode("");
    bubble.append(output);
    const characters = new Intl.Segmenter("zh-CN", { granularity: "grapheme" }).segment(text);
    for (const { segment } of characters) {
        if (signal.aborted) {
            return;
        }
        const nearBottom = transcript.scrollHeight - transcript.scrollTop - transcript.clientHeight < 32;
        output.appendData(segment);
        if (nearBottom) {
            scrollToLatest();
        }
        await new Promise(resolve => setTimeout(resolve, 30));
    }
    bubble.classList.remove("typing");
    bubble.removeAttribute("aria-busy");
}

loginForm.addEventListener("submit", async event => {
    event.preventDefault();
    const data = { employeeId: employeeId.value.trim(), name: employeeName.value.trim() };
    if (!data.employeeId || !data.name) {
        showError(loginError, "请输入工号和姓名。");
        (data.employeeId ? employeeName : employeeId).focus();
        return;
    }
    showError(loginError);
    loginButton.disabled = true;
    try {
        showChat(await request("/api/login", { method: "POST", data }));
    } catch (error) {
        showError(loginError, errorMessage(error));
    } finally {
        loginButton.disabled = false;
    }
});

logoutButton.addEventListener("click", async () => {
    loggingOut = true;
    logoutButton.disabled = true;
    updateSendButton();
    showError(chatError);
    try {
        await request("/api/login", { method: "DELETE" });
        loginForm.reset();
        showLogin();
    } catch (error) {
        showError(chatError, errorMessage(error));
    } finally {
        loggingOut = false;
        logoutButton.disabled = false;
        updateSendButton();
    }
});

chatForm.addEventListener("submit", async event => {
    event.preventDefault();
    if (activeRequest || loggingOut) {
        return;
    }
    const message = messageInput.value.trim();
    if (!message) {
        showError(chatError, "请输入消息。");
        return;
    }
    showError(chatError);
    const controller = new AbortController();
    activeRequest = controller;
    updateSendButton();
    const { item } = addMessage("user", message);
    messageInput.value = "";
    replyStatus.textContent = "助手正在回复。";
    try {
        const response = await request("/api/chat", { method: "POST", data: { message }, signal: controller.signal });
        if (!controller.signal.aborted) {
            await typeReply(response.reply, controller.signal);
        }
    } catch (error) {
        if (controller.signal.aborted) {
            return;
        }
        if (error.status === 401) {
            showLogin("登录已过期，请重新登录。");
            return;
        }
        item.remove();
        if (!messageInput.value) {
            messageInput.value = message;
        }
        showError(chatError, errorMessage(error));
    } finally {
        if (activeRequest === controller) {
            activeRequest = null;
            replyStatus.textContent = "";
            updateSendButton();
        }
    }
});

messageInput.addEventListener("keydown", event => {
    if (event.key === "Enter" && !event.shiftKey && !event.isComposing) {
        event.preventDefault();
        chatForm.requestSubmit();
    }
});

request("/api/login").then(showChat).catch(error => {
    showLogin(error.status === 401 ? "" : errorMessage(error));
});
