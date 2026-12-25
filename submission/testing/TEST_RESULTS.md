# Test Execution & Results

## Test Commands (Windows PowerShell)

```powershell
# Unit tests only (RulesTest, SupportServiceTest)
mvn test

# Full build + unit tests + integration tests (ApiIT, DispatchIT)
mvn verify
```

## Required Test Database Setup

Integration tests (`ApiIT`, `DispatchIT`) run under `@ActiveProfiles("test")` using [`src/test/resources/application-test.yml`](../../src/test/resources/application-test.yml), which connects to `TEST_DATABASE_URL` (default `jdbc:postgresql://localhost:5432/tomato_test`) with PostGIS enabled.

Run the setup script once on Windows to provision `tomato` and `tomato_test` with PostGIS:

```powershell
.\scripts\setup-db.ps1
```

## Verified Test Results

| Suite | Plugin | Tests | Passed | Failed | Errors | Skipped | Status |
|---|---|---|---|---|---|---|---|
| `com.tomato.live.RulesTest` | Surefire | 3 | 3 | 0 | 0 | 0 | Passed |
| `com.tomato.live.SupportServiceTest` | Surefire | 1 | 1 | 0 | 0 | 0 | Passed |
| `com.tomato.live.ApiIT` | Failsafe | 6 | 6 | 0 | 0 | 0 | Passed |
| `com.tomato.live.DispatchIT` | Failsafe | 7 | 7 | 0 | 0 | 0 | Passed |
| **Total** | | **17** | **17** | **0** | **0** | **0** | **BUILD SUCCESS** |

- **Previously verified baseline:** 17 tests passed (4 unit + 13 integration).
- **Latest run:** Executed after final project edits via `mvn verify` — all 17 tests passed.
