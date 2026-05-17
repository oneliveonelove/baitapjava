# PBJ Online Judge — Yêu cầu chức năng

## Tổng quan

Ứng dụng Java (Spring Boot) cung cấp giao diện Web để tự động phân tích đề thi lập trình thi đấu (ICPC/IOI) và sinh testcase nhờ AI.

## Tech Stack

| Thành phần | Công nghệ |
|---|---|
| Ngôn ngữ | Java 17+ |
| Framework | Spring Boot 3.2 (Web, Data JPA, Thymeleaf) |
| Giao diện | Thymeleaf + Bootstrap |
| Database | SQLite (qua Hibernate Community Dialects) |
| AI Integration | Ollama Cloud / Google Gemini (qua LangChain4j + REST) |
| Build | Maven |

## Module chức năng

### 1. Quản lý đề thi (Problem Management)

- Tạo bài tập mới qua giao diện Web.
- Nhập đề bài bằng **text** (hỗ trợ mô tả tự do).
- Lưu trữ vào SQLite: `id`, `title`, `description`, `time_limit`, `memory_limit`, `input_format`, `output_format`, `constraints`, `created_at`.

### 2. Phân tích & Sinh Testcase bằng AI

- Gửi đề bài đến LLM với System Prompt chuyên biệt (đóng vai "Người ra đề ICPC").
- AI trả về JSON có cấu trúc:
  - `understanding` — Tóm tắt logic bài toán
  - `input_format` & `output_format` — Định dạng dữ liệu
  - `constraints` — Giới hạn biến
  - `testcases` — Mảng `{input, expected_output}` (sample + hidden)
  - `checker_code` — Code C++/Java custom checker (tùy chọn, nếu bài có nhiều đáp án đúng)
- Lưu testcase vào bảng `TestCase`: `id`, `problem_id`, `input_data`, `output_data`, `is_sample`.

### 3. Chạy thử & Xác thực Testcase (Validator Engine)

- Dán source code (C++, Java, Python) làm code mẫu.
- Đánh dấu kỳ vọng: **AC** (Accepted), **WA** (Wrong Answer), **TLE** (Time Limit Exceeded).
- Code Runner (sandbox cơ bản qua `ProcessBuilder`):
  - **AC**: Pass 100% testcase.
  - **WA/TLE**: Phải fail hoặc quá thời gian ở một số testcase → chứng minh testcase đủ mạnh.
- Nút **"Auto-Generate AC Code"**: AI tự viết code chuẩn (AC) dựa trên đề bài để gen/verify output.

### 4. Custom Checker

- Nếu AI trả về `checker_code` hợp lệ, hệ thống compile và dùng checker thay vì so sánh chuỗi.
- Nếu không có checker, mặc định so sánh output bằng chuỗi (trim whitespace).

## Cấu trúc dự án

```
src/main/java/com/pbj/
├── PbjApplication.java          # Entry point
├── controller/                  # MVC Controllers
├── dto/                         # Data Transfer Objects
├── entity/                      # JPA Entities (Problem, TestCase)
├── repository/                  # Spring Data Repositories
└── service/
    ├── AiIntegrationService.java    # Gọi LLM, parse JSON, sinh testcase
    ├── CodeExecutionService.java    # Compile & chạy code (C++, Java, Python)
    ├── GeminiChatService.java       # Client cho Google Gemini API
    ├── OllamaChatService.java       # Client cho Ollama Cloud API
    ├── IcpcPromptAugmenter.java     # Tăng cường prompt cho đề ICPC
    ├── JobQueueService.java         # Hàng đợi tác vụ nền
    ├── OcrService.java              # OCR qua Google Cloud Vision (tùy chọn)
    └── ProblemService.java          # Business logic quản lý bài & testcase
```
