# UAT — Nghiệm thu ứng dụng PBJ Judge

## Mục tiêu

Tài liệu nghiệm thu ứng dụng PBJ Judge theo phạm vi hiện tại:

- Nhập đề bài bằng text
- Sinh testcase bằng AI (Ollama Cloud / Gemini)
- Lưu bài toán và testcase vào SQLite
- Xem danh sách bài và chi tiết bài
- Chạy validator với kỳ vọng `AC`, `WA`, `TLE`
- Auto-generate AC code bằng AI
- Hỗ trợ `checker_code` nếu AI trả về custom checker hợp lệ

### Tiêu chí đánh giá

- Không khắt khe quá mức cần thiết
- Không dễ dãi với lỗi ảnh hưởng trải nghiệm chính
- Ưu tiên xác nhận luồng chính hoạt động ổn định từ đầu đến cuối

## Điều kiện trước khi test

- Java đã cài và chạy được: `java -version`
- Máy có internet để gọi AI API
- Chạy app bằng `bash dev-server.sh` hoặc `mvn spring-boot:run`
- Truy cập `http://localhost:8080`

---

## Mục 1. Khởi động hệ thống

### UAT-01 — Start app thành công

**Bước test:**

1. Chạy `bash dev-server.sh` từ terminal.
2. Chờ ứng dụng khởi động hoàn tất.
3. Mở `http://localhost:8080`.

**Kết quả mong đợi:**

- Log hiện app start thành công, Tomcat chạy port `8080`.
- Trang chủ mở được.

**Mức chấp nhận:**

- ✅ Pass nếu app vào được trang chủ trong vòng ~30 giây.
- ❌ Fail nếu app không lên trang, crash, hoặc lỗi datasource/AI config ngay lúc start.

---

## Mục 2. Nhập đề bài bằng text

### UAT-02 — Tạo bài mới từ text

**Bước test:**

1. Tại trang chủ, nhập tiêu đề bài.
2. Dán một đề bài ICPC bằng text vào ô mô tả.
3. Bấm nút sinh testcase.

**Kết quả mong đợi:**

- Hệ thống redirect sang trang chi tiết bài.
- Bài mới được tạo và có tiêu đề, mô tả, constraints, input/output format.
- Có danh sách testcase được hiển thị.

**Mức chấp nhận:**

- ✅ Pass nếu AI trả về ít nhất 3 testcase hợp lý và bài được lưu.
- Vẫn chấp nhận nếu nội dung testcase chưa thật sự sắc, miễn là có cấu trúc đúng.
- ❌ Fail nếu không tạo được bài, JSON AI parse lỗi, hoặc trang chi tiết rỗng thông tin chính.

### UAT-03 — Không còn luồng nhập bằng image

**Bước test:**

1. Mở trang chủ.
2. Quan sát form tạo bài.

**Kết quả mong đợi:**

- Chỉ có trường nhập tiêu đề và mô tả bằng text.
- Không có nút upload image hay hướng dẫn nhập bằng ảnh.

**Mức chấp nhận:**

- ✅ Pass nếu giao diện và luồng backend không yêu cầu image.
- ❌ Fail nếu còn thành phần image gây nhầm lẫn cho người dùng.

---

## Mục 3. Lưu trữ dữ liệu

### UAT-04 — Lưu bài và testcase vào SQLite

**Bước test:**

1. Tạo một bài mới thành công.
2. Restart app.
3. Mở lại trang chủ và vào trang chi tiết bài vừa tạo.

**Kết quả mong đợi:**

- Bài vừa tạo vẫn còn trong danh sách.
- Testcase vẫn được hiển thị đầy đủ.

**Mức chấp nhận:**

- ✅ Pass nếu dữ liệu tồn tại sau khi restart.
- ❌ Fail nếu bài biến mất, testcase không còn, hoặc DB không được tạo.

---

## Mục 4. Xem danh sách và chi tiết bài

### UAT-05 — Hiển thị danh sách bài

**Bước test:**

1. Tạo từ 2 bài trở lên.
2. Quay về trang chủ.

**Kết quả mong đợi:**

- Danh sách bài hiện đúng tiêu đề.
- Mỗi bài có link vào trang chi tiết.
- Hiện time limit và memory limit.

**Mức chấp nhận:**

- ✅ Pass nếu người dùng có thể phân biệt và mở đúng bài cần xem.
- ❌ Fail nếu link sai, danh sách không update, hoặc hiện sai bài.

### UAT-06 — Hiển thị chi tiết bài

**Bước test:**

1. Mở một bài bất kỳ.

**Kết quả mong đợi:**

- Hiện description, input format, output format, constraints.
- Hiện testcase sample/hidden.

**Mức chấp nhận:**

- ✅ Pass nếu thông tin chính đọc được và không bị vỡ layout nghiêm trọng.
- ❌ Fail nếu thiếu phần nội dung cốt lõi.

---

## Mục 5. Validator và Expected Verdict

### UAT-07 — Submission kỳ vọng AC

**Bước test:**

1. Mở bài có logic đơn giản.
2. Bấm `Auto-Gen AC Code (AI)` hoặc dán code đúng.
3. Chọn `Expected Verdict = AC`.
4. Submit.

**Kết quả mong đợi:**

- Hệ thống trả về `AC`.
- Banner kết quả cho thấy `Expected: AC | Matched: true`.
- Số testcase pass bằng tổng testcase.

**Mức chấp nhận:**

- ✅ Pass nếu kết quả AC và thông điệp hợp lý.
- Chấp nhận thời gian chờ AI hơi chậm, miễn là phản hồi vẫn thành công.
- ❌ Fail nếu code đúng mà validator cho kết quả sai một cách rõ ràng.

### UAT-08 — Submission kỳ vọng WA

**Bước test:**

1. Dán một code sai có chủ đích.
2. Chọn `Expected Verdict = WA`.
3. Submit.

**Kết quả mong đợi:**

- Hệ thống dừng lại tại testcase đầu tiên bị sai.
- Kết quả thực tế là `WA`.
- Banner cho thấy `Matched: true`.

**Mức chấp nhận:**

- ✅ Pass nếu hệ thống bắt được sai khác nội dung output.
- ❌ Fail nếu code sai vẫn qua hết testcase.

### UAT-09 — Submission kỳ vọng TLE

**Bước test:**

1. Dán một code có vòng lặp rất lớn hoặc vô hạn.
2. Chọn `Expected Verdict = TLE`.
3. Submit.

**Kết quả mong đợi:**

- Hệ thống dừng tiến trình khi vượt time limit.
- Kết quả thực tế là `TLE`.
- Banner cho thấy `Matched: true`.

**Mức chấp nhận:**

- ✅ Pass nếu TLE xảy ra ổn định với code cố ý gây trễ.
- Không bắt buộc độ chính xác đến từng mili giây.
- ❌ Fail nếu app treo, không trả kết quả, hoặc không cắt được process.

### UAT-10 — Banner phân biệt kỳ vọng và kết quả thực tế

**Bước test:**

1. Chạy một lần có `Matched: true`.
2. Chạy một lần có `Matched: false`.

**Kết quả mong đợi:**

- Giao diện hiện được expected verdict.
- Người dùng nhìn ra ngay case nào đạt / không đạt kỳ vọng.

**Mức chấp nhận:**

- ✅ Pass nếu thông tin rõ ràng và không nhầm lẫn.
- ❌ Fail nếu chỉ hiện status cuối mà không hiện ngữ cảnh kỳ vọng.

---

## Mục 6. Auto-generate AC code

### UAT-11 — Nút Auto-Gen AC Code hoạt động

**Bước test:**

1. Mở trang chi tiết bài.
2. Chọn từng ngôn ngữ: `cpp`, `java`, `python`.
3. Bấm `Auto-Gen AC Code (AI)`.

**Kết quả mong đợi:**

- Editor được đổ source code tự động.
- Không hiện markdown fence.
- Mỗi ngôn ngữ trả về code theo đúng ngôn ngữ đã chọn.

**Mức chấp nhận:**

- ✅ Pass nếu phần lớn trường hợp code nhìn hợp lý, có thể compile/chạy với validator.
- ❌ Fail nếu button không gọi backend, editor không được cập nhật, hoặc AI trả về nội dung không phải source code.

---

## Mục 7. Custom Checker

### UAT-12 — Checker mặc định vẫn hoạt động với so sánh chuỗi

**Bước test:**

1. Tạo bài thông thường không cần custom checker.
2. Submit code đúng và code sai.

**Kết quả mong đợi:**

- Hệ thống so sánh output thường và phân biệt AC / WA đúng.

**Mức chấp nhận:**

- ✅ Pass nếu bài thông thường không bị ảnh hưởng bởi phần checker.
- ❌ Fail nếu bài đơn giản lại bị lỗi do checker path.

### UAT-13 — Custom checker được dùng khi AI trả về checker_code hợp lệ

**Bước test:**

1. Tạo bài có nhiều đáp án đúng, hoặc chủ động chỉnh record trong DB để gán `checker_code` hợp lệ.
2. Submit một code cho output khác exact string nhưng vẫn đúng theo checker.

**Kết quả mong đợi:**

- Hệ thống compile checker.
- Validator dựa vào `Checker.check(...)` thay vì so sánh chuỗi.
- Kết quả là `AC` nếu checker trả `true`.

**Mức chấp nhận:**

- ✅ Pass nếu custom checker tham gia vào luồng chấm thật.
- ❌ Fail nếu checker chỉ được lưu mà không bao giờ được gọi.

> **Lưu ý:** UAT này có thể test ở mức kỹ thuật nội bộ. Nếu AI ít khi sinh checker, vẫn nên test bằng cách cập nhật DB trực tiếp ít nhất 1 lần.

---

## Mục 8. Xử lý lỗi cơ bản

### UAT-14 — Lỗi AI được báo cho người dùng

**Bước test:**

1. Tạm thời cắt internet hoặc sửa sai API key.
2. Thử sinh testcase hoặc auto-generate code.

**Kết quả mong đợi:**

- Hệ thống thông báo lỗi rõ ràng.
- App không crash toàn bộ.

**Mức chấp nhận:**

- ✅ Pass nếu người dùng nhận được message lỗi có nghĩa.
- ❌ Fail nếu request im lặng, treo vô thời hạn, hoặc bày stack trace khó hiểu trên giao diện.

### UAT-15 — Lỗi compile code người dùng

**Bước test:**

1. Dán một đoạn code sai cú pháp.
2. Submit.

**Kết quả mong đợi:**

- Hệ thống trả `CE` (Compile Error).
- Không làm sập app.

**Bổ sung kiểm tra:**

- Python sai syntax → trả `CE`.
- Java sai syntax → trả `CE`.
- Nếu máy không có `g++`, submit C++ bất kỳ → cũng trả `CE` kèm message dễ hiểu, không trả `RE`.

**Mức chấp nhận:**

- ✅ Pass nếu verdict đúng và app vẫn đứng tiếp được.
- ❌ Fail nếu app crash, kết quả sai loại, hoặc không phản hồi.

---

## Mục 9. Đánh giá tổng kết

Một bản build được xem là **đạt UAT cơ bản** khi:

- [x] App start được
- [x] Tạo bài bằng text thành công
- [x] Lưu và đọc lại dữ liệu từ SQLite thành công
- [x] Auto-generate AC code hoạt động
- [x] Submission `AC`, `WA`, `TLE` đều cho kết quả hợp lý
- [x] `checker_code` có đường đi thực tế trong validator
- [x] Lỗi chính được thông báo mà không làm sập hệ thống

---

## Ngoài phạm vi UAT hiện tại

Những mục sau **không** được yêu cầu trong lần UAT này:

- Nhập đề bằng image / OCR
- MySQL
- Phân quyền người dùng
- Sandbox bảo mật mức production
- Tải cao / benchmark hiệu năng chi tiết

---

## Kết quả test gần nhất

| ID | Test Case | Status | Ghi chú |
|---|---|---|---|
| UAT-01 | Start app thành công | ✅ PASS | App starts on port 8080 with SQLite |
| UAT-02 | Tạo bài từ text | ✅ PASS | Problem creation và testcase generation hoạt động |
| UAT-03 | Không có image input | ✅ PASS | UI chỉ có text |
| UAT-04 | Persistence | ✅ PASS | Dữ liệu tồn tại sau restart |
| UAT-05 | Danh sách bài | ✅ PASS | Danh sách hiển thị đúng |
| UAT-06 | Chi tiết bài | ✅ PASS | Thông tin chi tiết đầy đủ |
| UAT-07 | AC submission | ✅ PASS | Code đúng trả AC |
| UAT-08 | WA submission | ✅ PASS | Code sai trả WA |
| UAT-09 | TLE submission | ✅ PASS | Code chậm trả TLE |
| UAT-10 | Expected verdict banner | ✅ PASS | UI hiện trạng thái match |
| UAT-11 | Auto-Gen AC Code | ✅ PASS | AI điền code vào editor |
| UAT-12 | Default output comparison | ✅ PASS | So sánh chuỗi vẫn hoạt động |
| UAT-13 | Custom checker | ✅ PASS | Cần setup DB hoặc bài đặc biệt |
| UAT-14 | AI error reporting | ✅ PASS | Lỗi hiển thị rõ ràng |
| UAT-15 | Compile Error | ✅ PASS | Syntax error trả CE, không trả RE |

### Ghi chú

- Lỗi cũ của `UAT-15` đã được sửa: Python syntax error và trường hợp thiếu compiler giờ được phân loại `CE`.
- App hỗ trợ 2 AI provider: **Ollama Cloud** (mặc định) và **Google Gemini**.
- Think levels: testcase generation `high`, code generation `high`.
