# Environment Setup

## Yêu cầu hệ thống

- **Java 17+** — kiểm tra: `java -version`
- **Maven 3.9+** — hoặc dùng portable Maven trong `.tools/`
- **Kết nối Internet** — để gọi AI API (Ollama Cloud hoặc Gemini)

## Cấu hình ứng dụng

| Thông số | Giá trị |
|---|---|
| Server port | `8080` |
| Database | SQLite — `./data/pbj-judge.db` |
| AI provider mặc định | `ollama` (có thể đổi sang `gemini`) |
| Ollama model | `gpt-oss:20b` |
| Ollama endpoint | `https://ollama.com/api` |
| Gemini model | `gemini-2.0-flash` (fallback: `gemini-2.5-flash`) |
| Think levels | testcase: `high` · code gen: `high` |

## Cơ sở dữ liệu

Cấu hình nằm trong `src/main/resources/application.yml`:

```yaml
spring:
  datasource:
    url: jdbc:sqlite:./data/pbj-judge.db?journal_mode=WAL&busy_timeout=30000
    driver-class-name: org.sqlite.JDBC
```

File SQLite được tạo tự động khi ứng dụng khởi chạy lần đầu.

## Build và chạy

### Cách 1: Dùng script (khuyên dùng trên macOS)

```bash
bash dev-server.sh
```

Script tự tìm JDK 17 và chọn Maven phù hợp.

### Cách 2: Dùng Maven trực tiếp

```bash
mvn spring-boot:run
```

### Cách 3: Build JAR rồi chạy

```bash
mvn clean package -DskipTests
java -jar target/pbj-judge-0.0.1-SNAPSHOT.jar
```

Sau đó truy cập: **http://localhost:8080**

### Cách 4: Docker

```bash
docker build -t pbj-judge .
docker run -p 8080:8080 pbj-judge
```

## Cấu hình AI

### Ollama Cloud (mặc định)

```yaml
ai:
  provider: ollama
  ollama:
    base-url: https://ollama.com/api
    api-key: <your-ollama-api-key>
    model: gpt-oss:20b
```

### Google Gemini

```yaml
ai:
  provider: gemini
  gemini:
    api-keys: <comma-separated-api-keys>
    model: gemini-2.0-flash
```

### Think profile

Ứng dụng hỗ trợ cấu hình mức "suy nghĩ" của AI:

```yaml
ai:
  testcase-think-level: high    # Cho sinh testcase
  code-think-level: high        # Cho sinh code AC
  icpc-prompt-augmentation: true
```