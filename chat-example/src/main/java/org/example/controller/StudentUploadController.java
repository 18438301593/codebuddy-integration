package org.example.controller;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import com.codebuddy.chat.CodeBuddyFileLookup;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.example.service.ChatLoginService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
public class StudentUploadController {
    private static final Logger log = LoggerFactory.getLogger(StudentUploadController.class);
    private static final Resource UPLOAD_PAGE = new ClassPathResource("pages/upload.html");

    private final ChatLoginService loginService;
    private final CodeBuddyFileLookup fileLookup;

    @GetMapping(value = "/upload.html", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<Resource> page(HttpServletRequest request) {
        try {
            loginService.requireUser(request);
        } catch (ResponseStatusException failure) {
            if (!HttpStatus.UNAUTHORIZED.equals(failure.getStatusCode())) {
                throw failure;
            }
            return ResponseEntity.status(HttpStatus.SEE_OTHER).cacheControl(CacheControl.noStore())
                    .location(URI.create("/?next=upload")).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(new MediaType("text", "html", StandardCharsets.UTF_8)).body(UPLOAD_PAGE);
    }

    @PostMapping(value = "/api/student-upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, String>> submit(
            @RequestParam(name = "studentId", required = false) String studentId,
            @RequestParam(name = "file", required = false) MultipartFile file, HttpServletRequest request) {
        String employeeId = loginService.requireUser(request).getEmployeeId();
        if (studentId == null || !studentId.matches("[0-9]+")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入数字学号。");
        }
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择一个非空文件。");
        }

        String instructions = """
                查询当前文件中学号为 %s 的学生姓名。按学号原样精确匹配，保留前导零。
                查不到就只返回“未找到”。查到时只返回姓名，不加任何修饰，不要猜测或编造。
                """
                .formatted(studentId);
        try {
            String result = fileLookup.lookup(employeeId, file.getOriginalFilename(), file.getBytes(), instructions);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("result", result));
        } catch (SocketTimeoutException failure) {
            log.warn("CodeBuddy file lookup timed out", failure);
            throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "文件处理超时，请稍后重试。", failure);
        } catch (IOException failure) {
            log.warn("CodeBuddy file lookup failed", failure);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "文件处理或清理失败，请稍后重试。", failure);
        }
    }
}
