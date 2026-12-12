"use strict";

const form = document.querySelector("#upload-form");
const studentId = document.querySelector("#student-id");
const studentFile = document.querySelector("#student-file");
const send = document.querySelector("#upload-send");
const uploadStatus = document.querySelector("#upload-status");
const result = document.querySelector("#upload-result");
const error = document.querySelector("#upload-error");
const uploadView = document.querySelector("#upload-view");
const authStatus = document.querySelector("#upload-auth-status");
const logoutButton = document.querySelector("#upload-logout");

function goToLogin() {
    uploadView.hidden = true;
    window.location.replace("/?next=upload");
}

async function showUploadForCurrentUser() {
    try {
        const response = await fetch("/api/login", { headers: { Accept: "application/json" } });
        if (response.status === 401) {
            goToLogin();
            return;
        }
        if (!response.ok) throw new Error("Unable to read login status");
        const user = await response.json();
        document.querySelector("#upload-user-name").textContent = user.name;
        document.querySelector("#upload-user-id").textContent = "工号 " + user.employeeId;
        authStatus.hidden = true;
        uploadView.hidden = false;
    } catch {
        authStatus.textContent = "无法读取登录状态，请刷新页面重试。";
    }
}

logoutButton.addEventListener("click", async () => {
    logoutButton.disabled = true;
    try {
        const response = await fetch("/api/login", { method: "DELETE" });
        if (response.ok || response.status === 401) {
            goToLogin();
            return;
        }
        showError("退出登录失败，请重试。");
    } catch {
        showError("无法连接登录接口，请重试。");
    } finally {
        logoutButton.disabled = false;
    }
});

function showError(message = "", field) {
    error.textContent = message;
    error.hidden = !message;
    studentId.removeAttribute("aria-invalid");
    studentFile.removeAttribute("aria-invalid");
    if (field) {
        field.setAttribute("aria-invalid", "true");
        field.focus();
    }
}

studentId.addEventListener("input", () => {
    const cursor = studentId.selectionStart;
    const value = studentId.value.replace(/[^0-9]/g, "");
    if (studentId.value !== value) {
        const nextCursor = studentId.value.slice(0, cursor).replace(/[^0-9]/g, "").length;
        studentId.value = value;
        studentId.setSelectionRange(nextCursor, nextCursor);
    }
    if (studentId.hasAttribute("aria-invalid")) showError();
});

studentFile.addEventListener("change", () => {
    if (studentFile.hasAttribute("aria-invalid")) showError();
});

async function readResult(response) {
    const contentType = response.headers.get("Content-Type") || "";
    const body = await response.text();
    if (!contentType.includes("json") || !body) {
        return { text: body, errorMessage: contentType.startsWith("text/plain") ? body.trim() : "" };
    }
    try {
        const json = JSON.parse(body);
        if (typeof json === "string") return { text: json, errorMessage: json };
        const detail = json?.detail || json?.message;
        const text = typeof json?.result === "string" ? json.result : JSON.stringify(json, null, 2);
        return { text, errorMessage: typeof detail === "string" ? detail : "" };
    } catch {
        return { text: body };
    }
}

form.addEventListener("submit", async event => {
    event.preventDefault();
    if (send.disabled || logoutButton.disabled || uploadView.hidden) return;
    if (!/^[0-9]+$/.test(studentId.value)) {
        showError("请输入数字学号。", studentId);
        return;
    }
    if (!studentFile.files.length) {
        showError("请选择要发送的文件。", studentFile);
        return;
    }

    const data = new FormData(form);
    showError();
    send.disabled = studentId.disabled = studentFile.disabled = true;
    result.hidden = true;
    result.textContent = "";
    uploadStatus.textContent = "正在提交，请稍候…";
    try {
        const response = await fetch(form.action, {
            method: "POST",
            headers: { Accept: "application/json, application/problem+json, text/plain" },
            body: data
        });
        if (response.status === 401) {
            goToLogin();
            return;
        }
        const { text, errorMessage } = await readResult(response);
        if (!response.ok) {
            uploadStatus.textContent = "提交失败。";
            showError(errorMessage || `请求失败（HTTP ${response.status}），请重试。`);
            return;
        }
        result.textContent = text;
        result.hidden = !text.trim();
        uploadStatus.textContent = result.hidden ? "提交成功，接口未返回内容。" : "提交成功。";
    } catch {
        uploadStatus.textContent = "提交失败。";
        showError("无法连接提交接口，请重试。");
    } finally {
        send.disabled = studentId.disabled = studentFile.disabled = false;
    }
});

window.addEventListener("pagehide", () => { uploadView.hidden = true; });
window.addEventListener("pageshow", event => { if (event.persisted) window.location.reload(); });
showUploadForCurrentUser();
