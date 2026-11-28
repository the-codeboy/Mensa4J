# mensa4j Developer Guide for AI Agents

## Project Overview

**mensa4j** is a Java library for accessing German university canteen (Mensa) meal data. It integrates two data sources:

1. **OpenMensa API** (REST) - General canteen data across Germany
2. **RWTH Aachen web scraping** (Jsoup) - Enhanced data for RWTH Aachen canteens with precise opening hours

**Key architectural decision**: RWTH canteens are "injected" over OpenMensa data via decorator pattern (`RWTHMensa` wraps base `Mensa`) to provide superior data quality for specific institutions.

## Architecture & Data Flow

### Core Components

- **`OpenMensa`** (singleton): Central registry managing all canteen instances. Call `OpenMensa.getInstance().reloadCanteens()` to populate from API.
- **`Mensa` interface**: Defines canteen contract with methods like `getMeals(Date)`, `isOpen(Date)`, `hasOpeningHours()`.
- **`MensaImpl`**: Default implementation fetching from OpenMensa REST API.
- **`RWTHMensa`**: Decorator scraping `studierendenwerk-aachen.de` for RWTH-specific canteens (IDs: 94-100, 187). See `injectRWTHCanteens()` for mapping.

### Cache System (Critical!)

The project uses a **two-layer caching strategy**:

- **`MensaCacheManager`**: High-level API coordinating meal and opening time caches.
- **`PersistentCache` interface**: Abstraction for cache backends (currently `FilePersistentCache` using JSON files).
- **Expiration**: Meals cached for 30 days, opening times for 7 days (see `MensaCacheManager` constants).
- **Bypass**: All `getMeals()` methods support optional `bypassCache` parameter.

**Pattern**: Always check cache before network calls in `getMeals()`/`isOpen()` methods. Cache writes happen after successful fetches.

### Data Models

- **`Meal`**: `name`, `category`, `notes` (allergens/tags), `prices` (student/employee/pupil/other).
- **`Prices`**: Nullable price fields as strings (e.g., "3.50").
- **`OpeningTimes`**: `startTime`/`endTime` as floats (11.5 = 11:30). Only `RWTHMensa` provides this.

## Development Workflows

### Build & Test

```bash
./gradlew build      # Compile + run tests
./gradlew test       # Run JUnit 5 tests only
./gradlew publishToMavenLocal  # Install locally
```

**Note**: Project uses Gradle wrapper. Requires JDK 8+.

### 
    Debugging RWTH Scraping

The `RWTHMensa` scraper is fragile to HTML changes:

- URLs follow pattern: `https://www.studierendenwerk-aachen.de/speiseplaene/{webName}-w.html`
- Some canteens have dual names (e.g., ID 94 = "templergraben" OR "bistro-templergraben").
- Regex for opening hours: `(Mo\.|Di\.|...) \d{2}:\d{2}−\d{2}:\d{2}` (note the specific minus character).
- Meal parsing uses CSS selectors: `table.menues tbody tr` → extract category, description, price.

**Run standalone test**: `OpenMensa.getInstance().reloadRWTHCanteens()` + iterate with `instanceof RWTHMensa`.

## Project-Specific Conventions

### Singleton Pattern

`OpenMensa.getInstance()` is the **only** entry point. Never instantiate `OpenMensa` directly.

### Date Handling

- **Always** use `Util.dateToString(Date)` for API calls (formats as `yyyy-MM-dd`).
- Methods accept both `Date` objects and `String` dates for flexibility.

### Null Handling

- `getMensa(int id)` returns `null` if not found (not `Optional`).
- Use `getOptionalMensa(int id)` for `Optional<Mensa>` API.

### Sync Conflicts

The repo contains `.sync-conflict-*` files (Syncthing artifacts). **Ignore these**—they're stale copies. Always edit files without the suffix.

## Key Files Reference

| Path                             | Purpose                                            |
| -------------------------------- | -------------------------------------------------- |
| `OpenMensa.java`               | Singleton managing canteen registry and cache      |
| `api/Mensa.java`               | Core interface defining canteen operations         |
| `api/RWTHMensa.java`           | Web scraper for RWTH Aachen (complex HTML parsing) |
| `cache/MensaCacheManager.java` | Cache coordinator with expiration logic            |
| `Util.java`                    | HTTP client + date formatting utilities            |

## External Dependencies

- **Gson 2.8.9**: JSON serialization (OpenMensa API, cache storage)
- **Jsoup 1.15.3**: HTML parsing (RWTH scraping)
- **JUnit 5.8.2**: Testing framework

## Common Pitfalls

1. **Forgetting to call `reloadCanteens()`**: The singleton starts with empty registry.
2. **Cache bypassing**: Use `bypassCache=true` in tests to avoid stale data.
3. **Date format mismatches**: Always use `Util.dateToString()` for consistency.
4. **RWTH HTML changes**: Scraper breaks if Studierendenwerk redesigns site—check selectors first.
5. **Null prices**: Not all meals have prices; handle null `Prices` fields gracefully.
