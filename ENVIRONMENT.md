# Environment Setup

## Runtime requirements

- Java 17+ (`java -version`)
- Network access to `https://ollama.com/api`

## Current application configuration

- Server port: `8080`
- Database: SQLite file `./data/pbj-judge.db`
- AI provider: `Ollama Cloud` only
- Ollama model: `qwen3-vl:235b-instruct`
- Ollama endpoint: `https://ollama.com/api/chat`
- Ollama think levels:
  - testcase generation: `medium`
  - auto code generation: `low`

## Database setup

Default datasource values are in `src/main/resources/application.yml`:

- URL: `jdbc:sqlite:./data/pbj-judge.db`
- Driver: `org.sqlite.JDBC`

The SQLite database file is created automatically when the app starts.

## Build and run

If Maven is available:

```powershell
mvn spring-boot:run
```

If portable Maven is installed into `.tools`:

```powershell
.\.tools\apache-maven-3.9.9\bin\mvn.cmd spring-boot:run
```

Then open:

```text
http://localhost:8080
```

## AI configuration

The application no longer supports Gemini or OpenAI. It sends every AI request to Ollama Cloud using the configured bearer token in `application.yml`.

To rotate the API key later, update only:

```yaml
ai:
  ollama:
    api-key: <new-key>
```
