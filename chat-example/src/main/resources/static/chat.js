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
const returnToUpload = new URLSearchParams(window.location.search).get("next") === "upload";

if (returnToUpload) {
    document.querySelector("#login-title").textContent = "文件提交";
    document.querySelector("#login-description").textContent = "登录后提交学号和文件，查看查询结果。";
    document.querySelector("#login-action").textContent = "进入文件提交";
    document.querySelector('.page-switch [aria-current="page"]').removeAttribute("aria-current");
    document.querySelector('.page-switch a[href="/upload.html"]').setAttribute("aria-current", "page");
}

let activeRequest = null;
let loggingOut = false;

async function requestResponse(path, { method = "GET", data, signal, accept = "application/json" } = {}) {
    const options = { method, signal, headers: { Accept: accept } };
    if (data !== undefined) {
        options.headers["Content-Type"] = "application/json";
        options.body = JSON.stringify(data);
    }
    const response = await fetch(path, options);
    if (!response.ok) {
        const body = await response.json().catch(() => ({}));
        const error = new Error(body.detail || "请求失败，请重试。");
        error.status = response.status;
        throw error;
    }
    return response;
}

async function request(path, options) {
    const response = await requestResponse(path, options);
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
    if (returnToUpload) {
        window.location.replace("/upload.html");
        return;
    }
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

function createTurn() {
    const { item, bubble } = addMessage("assistant", "");
    item.classList.add("turn");
    const content = document.createElement("div");
    content.className = "turn-content";
    const status = document.createElement("p");
    status.className = "turn-status";
    status.textContent = "正在连接 CodeBuddy…";
    bubble.replaceWith(content, status);

    const tools = new Map();
    let text = null;
    let thought = null;
    let plan = null;
    const appendText = (target, value) => target.append(document.createTextNode(value));

    function updateTool(event) {
        let tool = tools.get(event.id);
        if (!tool) {
            const row = document.createElement("div");
            row.className = "tool-event";
            const name = document.createElement("strong");
            const state = document.createElement("span");
            name.textContent = "工具调用";
            row.append(name, state);
            content.append(row);
            tool = { row, name, state };
            if (event.id) {
                tools.set(event.id, tool);
            }
        }
        if (event.title) {
            tool.name.textContent = event.title;
        }
        const states = {
            pending: "等待中", running: "运行中", in_progress: "运行中",
            completed: "已完成", failed: "失败", cancelled: "已取消"
        };
        tool.row.dataset.status = Object.hasOwn(states, event.status) ? event.status : "running";
        tool.state.textContent = states[tool.row.dataset.status];
    }

    function showState(message, style = "") {
        status.textContent = message;
        status.dataset.state = style;
        replyStatus.textContent = message;
        if (style) {
            item.removeAttribute("aria-busy");
        }
    }
    item.setAttribute("aria-busy", "true");

    return {
        render(event) {
            const nearBottom = transcript.scrollHeight - transcript.scrollTop - transcript.clientHeight < 40;
            if (event.type !== "text") text = null;
            if (["text", "tool", "plan", "permission"].includes(event.type)) thought = null;

            switch (event.type) {
                case "status":
                    showState(event.text);
                    break;
                case "text":
                    if (!event.text) break;
                    if (!text) {
                        text = document.createElement("p");
                        text.className = "bubble";
                        content.append(text);
                    }
                    appendText(text, event.text);
                    showState("正在回复…");
                    break;
                case "thought": {
                    if (!event.text) break;
                    if (!thought) {
                        const details = document.createElement("details");
                        details.className = "thought-event";
                        const label = document.createElement("summary");
                        label.textContent = "思考过程";
                        thought = document.createElement("p");
                        details.append(label, thought);
                        content.append(details);
                    }
                    appendText(thought, event.text);
                    showState("正在思考…");
                    break;
                }
                case "tool":
                    updateTool(event);
                    break;
                case "plan":
                    if (!event.text) break;
                    if (!plan) {
                        plan = document.createElement("p");
                        plan.className = "plan-event";
                        content.append(plan);
                    }
                    plan.textContent = event.text;
                    break;
                case "permission": {
                    const notice = document.createElement("p");
                    notice.className = "permission-event";
                    notice.textContent = event.title ? `工具请求权限 · ${event.title}` : "工具请求权限";
                    content.append(notice);
                    break;
                }
                case "done":
                    if (event.status === "cancelled") showState("本轮已取消。", "cancelled");
                    else if (event.status === "refusal") showState("CodeBuddy 拒绝了这次请求。", "error");
                    else showState("回复完成。", "done");
                    break;
                case "error":
                    showState(event.text || "回复失败，请重试。", "error");
                    break;
            }
            if (nearBottom) scrollToLatest();
        }
    };
}

async function streamReply(message, signal, onEvent) {
    const response = await requestResponse("/api/chat", {
        method: "POST", data: { message }, signal, accept: "text/event-stream, application/problem+json"
    });
    if (!response.headers.get("Content-Type")?.startsWith("text/event-stream") || !response.body) {
        throw new Error("Expected an SSE response");
    }
    const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
    let buffer = "";
    let data = [];
    try {
        for (;;) {
            const { value, done } = await reader.read();
            if (done) throw new Error("The reply stream ended before completion");
            buffer += value;
            let newline;
            while ((newline = buffer.indexOf("\n")) !== -1) {
                const line = buffer.slice(0, newline).replace(/\r$/, "");
                buffer = buffer.slice(newline + 1);
                if (line.startsWith("data:")) {
                    data.push(line.slice(5).replace(/^ /, ""));
                } else if (line === "" && data.length) {
                    const event = JSON.parse(data.join("\n"));
                    data = [];
                    onEvent(event);
                    if (event.type === "done" || event.type === "error") return;
                }
            }
        }
    } finally {
        await reader.cancel().catch(() => {});
        reader.releaseLock();
    }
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
    addMessage("user", message);
    const turn = createTurn();
    messageInput.value = "";
    replyStatus.textContent = "助手正在回复。";
    try {
        await streamReply(message, controller.signal, turn.render);
    } catch (error) {
        if (controller.signal.aborted) {
            return;
        }
        if (error.status === 401) {
            showLogin("登录已过期，请重新登录。");
            return;
        }
        turn.render({ type: "error", text: error.status ? error.message : "回复连接中断，请重试。" });
    } finally {
        if (activeRequest === controller) {
            activeRequest = null;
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
