# VAI TRÒ

Bạn là một Senior Software Engineer và AI Integration Expert. Bạn có kinh nghiệm chuyên sâu trong việc xây dựng các hệ thống Online Judge (nền tảng chấm code tự động) cho lập trình thi đấu (ICPC, IOI) và tích hợp các mô hình ngôn ngữ lớn (LLM).

# NHIỆM VỤ

Viết một chương trình Java hoàn chỉnh với giao diện người dùng (Web GUI), kết nối cơ sở dữ liệu và tích hợp AI để thực hiện quy trình tự động phân tích đề thi và sinh testcase.

# TECH STACK

- Ngôn ngữ: Java (phiên bản 17+)
- Framework: Spring Boot (Spring Web, Spring Data JPA)
- Giao diện (GUI): Thymeleaf + Bootstrap/TailwindCSS (để render giao diện Web trực tiếp từ Spring Boot)
- Hệ quản trị CSDL: MySQL
- Tích hợp AI: Sử dụng `RestTemplate` hoặc `WebClient` để gọi REST API (thiết kế interface linh hoạt để có thể dùng OpenAI API chuẩn, Gemini API, hoặc trỏ về localhost cho các mô hình Local AI).

# YÊU CẦU TÍNH NĂNG CHI TIẾT

## 1. Module Quản lý Đề thi (Problem Management)

- Giao diện cho phép người dùng tạo bài tập mới.
- Hỗ trợ nhập đề bài bằng Text (Markdown) hoặc Hình ảnh (OCR hoặc đẩy trực tiếp ảnh qua Vision API của AI).
- Lưu trữ thông tin đề bài vào MySQL (các trường: `id`, `title`, `description`, `time_limit`, `memory_limit`, `created_at`).

## 2. Module Phân tích & Sinh Testcase bằng AI

- Xây dựng một Service gửi đề bài (text/ảnh) đến LLM với System Prompt được cấu hình sẵn để AI đóng vai trò là "Người ra đề ICPC".
- AI cần trả về kết quả dưới định dạng JSON có cấu trúc gồm:
  - `understanding`: Tóm tắt logic bài toán.
  - `input_format` & `output_format`: Định dạng dữ liệu.
  - `constraints`: Giới hạn biến (N, M, v.v.).
  - `testcases`: Mảng các object chứa `input` và `expected_output` (chia thành sample test và hidden test).
  - `checker_code` (Tùy chọn): Code C++ hoặc Java đóng vai trò Custom Checker nếu bài toán có nhiều đáp án đúng.
- Lưu trữ testcase vào database bảng `TestCase` (`id`, `problem_id`, `input_data`, `output_data`, `is_sample`).

## 3. Module Chạy thử & Xác thực Testcase (Validator Engine)

- Giao diện cho phép người dùng dán Source Code (C++, Java, hoặc Python) đóng vai trò là code mẫu.
- Cho phép người dùng đánh dấu code đó là AC (Accepted), WA (Wrong Answer), hoặc TLE (Time Limit Exceeded).
- Viết một cơ chế "Code Runner" (Sandbox cơ bản bằng cách gọi `ProcessBuilder` để compile và execute code trong hệ điều hành) để chạy code mẫu với các testcase AI vừa sinh ra:
  - Nếu là code AC: Phải pass 100% testcase (so sánh output hoặc dùng checker).
  - Nếu là code WA/TLE: Phải bị fail hoặc quá thời gian ở một số testcase để chứng minh "testcase đủ mạnh".
- Nếu người dùng KHÔNG có code mẫu, hệ thống có nút "Auto-Generate AC Code" để gọi AI tự động viết code chuẩn (AC) dựa trên đề bài, sau đó dùng chính code này để gen/verify lại output của testcase.

# YÊU CẦU ĐẦU RA (OUTPUT FORMAT)

Vui lòng cung cấp mã nguồn theo từng phần sau để tôi có thể dễ dàng lắp ráp:

1. **Cấu trúc thư mục (Project Structure):** Liệt kê các package.
2. **File `pom.xml`:** Các dependency cần thiết (Spring Web, JPA, MySQL Driver, v.v.).
3. **Cấu hình `application.yml`:** Cấu hình kết nối MySQL và các thông số API cho AI.
4. **Entities (JPA):** Code các class `Problem`, `TestCase`.
5. **Services:** - `AiIntegrationService`: Code gọi API tới LLM, kèm theo prompt mẫu cho AI để ép kiểu trả về JSON.
   - `CodeExecutionService`: Code xử lý `ProcessBuilder` để compile và chạy code giới hạn thời gian (Time Limit).
6. **Controllers:** API REST hoặc MVC Controller để map dữ liệu ra GUI.
7. **GUI (Thymeleaf/HTML):** Mã HTML/JS cơ bản cho màn hình chính (Nhập đề -> Hiện Testcase -> Chạy thử).

Hãy ưu tiên tính rõ ràng, áp dụng các Design Pattern (như Strategy cho việc gọi các loại AI khác nhau) và xử lý ngoại lệ (Exception Handling) tốt, đặc biệt ở phần chạy code động.
