# PBJ Online Judge (B-i-t-p Java)

PBJ Online Judge là một hệ thống hỗ trợ quản lý đề thi lập trình thi đấu (ICPC/IOI) tự động. Ứng dụng tích hợp AI để phân tích đề bài, tự động sinh testcase và kiểm tra tính đúng đắn của mã nguồn.

## 🚀 Tính năng chính

- **Quản lý đề thi**: Tạo và lưu trữ đề bài với đầy đủ giới hạn thời gian, bộ nhớ và định dạng I/O.
- **Tích hợp AI**: Sử dụng Google Gemini hoặc Ollama Cloud để:
  - Hiểu logic bài toán từ mô tả tự do.
  - Sinh bộ testcase mẫu và testcase ẩn.
  - Tự động sinh mã nguồn mẫu (AC Code) để kiểm thử.
- **Trình chấm bài (Code Runner)**: Hỗ trợ C++, Java, Python với cơ chế sandbox cơ bản.
- **Custom Checker**: Tự động sinh và sử dụng checker nếu bài toán có nhiều đáp án đúng.
- **OCR**: Hỗ trợ nhận diện đề bài từ hình ảnh (tùy chọn).

## 🛠️ Công nghệ sử dụng

- **Backend**: Java 17, Spring Boot 3.2 (JPA, Thymeleaf, Web).
- **Database**: SQLite (Gọn nhẹ, không cần cài đặt server DB).
- **AI Integration**: LangChain4j (Gemini, Ollama, OpenAI).
- **Build Tool**: Maven.

## 📋 Yêu cầu hệ thống

- **Java 17** (Bắt buộc).
- **Maven 3.9+** (Hoặc dùng script đính kèm).
- **Internet**: Để gọi API của các dịch vụ AI.

## 🛠️ Hướng dẫn cài đặt & Chạy

### 1. Cấu hình AI
Mở file `src/main/resources/application.yml` để cấu hình API Key:

```yaml
ai:
  provider: ollama # Hoặc "gemini"
  gemini:
    api-keys: YOUR_GEMINI_API_KEY
  ollama:
    base-url: https://ollama.com/api
    api-key: YOUR_OLLAMA_API_KEY
```

### 2. Chạy ứng dụng

#### Cách 1: Sử dụng Script (Khuyên dùng)
```bash
bash dev-server.sh
```

#### Cách 2: Sử dụng Maven trực tiếp
```bash
mvn spring-boot:run
```

#### Cách 3: Build và chạy file JAR
```bash
mvn clean package -DskipTests
java -jar target/pbj-judge-0.0.1-SNAPSHOT.jar
```

Sau khi chạy thành công, truy cập: [http://localhost:8080](http://localhost:8080)

## 🐳 Chạy với Docker

```bash
docker build -t pbj-judge .
docker run -p 8080:8080 pbj-judge
```

## 📂 Cấu trúc dự án

- `src/main/java/com/pbj/`: Mã nguồn Java.
- `src/main/resources/`: Cấu hình ứng dụng và giao diện Thymeleaf.
- `data/`: Nơi lưu trữ file SQLite `pbj-judge.db`.
- `bits/`: Thư viện `stdc++.h` hỗ trợ compile C++.

---
Phát triển bởi team PBJ.
