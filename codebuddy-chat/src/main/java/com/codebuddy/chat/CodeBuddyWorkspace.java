package com.codebuddy.chat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Map;

record CodeBuddyWorkspace(String directory, String separator) {
    static CodeBuddyWorkspace open(CodeBuddyHttp http, String employeeId) throws IOException {
        var info = http.readJson("GET", "/api/v1/info", null).path("data");
        String cwd = CodeBuddyHttp.requiredText(info, "cwd");
        String os = info.path("os").asString();
        boolean windows = "win32".equals(os) || "windows".equalsIgnoreCase(os);
        String directory = workspacePath(cwd, employeeId, windows);
        var path = Map.of("path", directory);
        if (!directoryExists(http, path)) {
            try {
                http.readJson("POST", "/api/v1/fs/mkdir", path);
            } catch (CodeBuddyHttp.HttpFailure failure) {
                // Another request for this employee may have just created the directory.
                if (!directoryExists(http, path)) {
                    throw failure;
                }
            }
        }
        return new CodeBuddyWorkspace(directory, windows ? "\\" : "/");
    }

    private static boolean directoryExists(CodeBuddyHttp http, Map<String, String> path) throws IOException {
        try {
            var entry = http.readJson("POST", "/api/v1/fs/stat", path).path("data").path("entry");
            if (!"directory".equals(entry.path("type").asString())) {
                throw new IOException("CodeBuddy workspace path is not a directory");
            }
            return true;
        } catch (CodeBuddyHttp.HttpFailure failure) {
            if (failure.status == 404) {
                return false;
            }
            throw failure;
        }
    }

    String resolve(String fileName) {
        return directory + separator + fileName;
    }

    static String workspacePath(String cwd, String employeeId, boolean windows) throws IOException {
        String separator = windows ? "\\" : "/";
        String root = windows ? cwd.replace('/', '\\') : cwd;
        if (employeeId.isBlank() || (windows ? !root.matches("(?s)(?:[A-Za-z]:\\\\|\\\\\\\\).*")
                : !root.startsWith("/"))) {
            throw new IOException("Invalid CodeBuddy workspace root or employee ID");
        }
        StringBuilder segment = new StringBuilder();
        for (byte value : employeeId.getBytes(StandardCharsets.UTF_8)) {
            if (value >= 'a' && value <= 'z' || value >= '0' && value <= '9'
                    || value == '-' || value == '_' || !windows && value >= 'A' && value <= 'Z') {
                segment.append((char) value);
            } else {
                segment.append('%').append(HexFormat.of().toHexDigits(value));
            }
        }
        if (windows && segment.toString().matches("con|prn|aux|nul|com[1-9]|lpt[1-9]")) {
            segment.replace(0, 1, "%" + HexFormat.of().toHexDigits((byte) segment.charAt(0)));
        }
        if (segment.length() > 255) {
            throw new IOException("Employee ID is too long for a workspace name");
        }
        return root + (root.endsWith(separator) ? "" : separator) + segment;
    }
}
