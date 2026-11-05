# AutoTiq - Agent Guidelines

## Git Commit Policy
**ABSOLUTE RULE - NO EXCEPTIONS**: NEVER EVER create git commits unless the user uses one of these EXACT phrases:
- "commit" / "commits" / "tu peux commit" / "fais un commit"
- "make a commit" / "create a commit"
- "commit this" / "commit that"

**FORBIDDEN INTERPRETATIONS:**
- "corrige les workflow" = FIX ONLY, DO NOT COMMIT
- "tu peux y aller" = DO THE WORK, DO NOT COMMIT
- "parfait" / "super" / "ok" = ACKNOWLEDGMENT, NOT COMMIT AUTHORIZATION
- "continue" = CONTINUE WORKING, DO NOT COMMIT

**MANDATORY WORKFLOW:**
1. Make the requested changes (code, docs, configs, etc.)
2. Build and test if applicable
3. Show git status and diff
4. **STOP and WAIT** for explicit commit authorization
5. Only run `git commit` if user explicitly says "commit"

**If you commit without explicit authorization:**
- You MUST immediately offer to `git reset HEAD~1` to undo the commit
- You MUST apologize and acknowledge the violation of this rule

## Git Push Policy
**ABSOLUTE RULE - NO EXCEPTIONS**: NEVER EVER push commits to remote repositories.
- **NEVER run `git push`** under any circumstances
- **DO NOT offer or suggest** to push commits
- **DO NOT ask** if the user wants to push
- The user will push manually when they decide to
- This applies to all git push operations: `git push`, `git push origin main`, `git push --tags`, etc.

## Commit Message Format
**REQUIRED**: All commit messages MUST follow Conventional Commits specification.
- Format: `<type>(<scope>): <description>`
- Types: `feat`, `fix`, `docs`, `style`, `refactor`, `test`, `chore`
- Example: `feat(map): add floating layer selection button`
- Example: `fix(markers): improve touch detection for marker deletion`
- Example: `docs(readme): update map interaction instructions`
- Keep description concise, use imperative mood ("add" not "added")

## Language Policy
**IMPORTANT**: All code, documentation, and commit messages MUST be in English, even if the conversation is in French.
- **Code**: Function names, variable names, class names, comments - all in English
- **Documentation**: All .md files must be in English (README.md, DEVELOPMENT.md, TODO.md, etc.)
- **Commit messages**: Always in English
- **Conversation**: Can be in French, but all written artifacts must be in English

## Build Commands
- **Java setup**: If gradle fails, set `export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"`
- Build: `./gradlew build`
- Run tests: `./gradlew test`
- Run single test: `./gradlew test --tests "com.cussou.autotiq.domain.usecase.AddMapPointUseCaseTest"`
- Run instrumented tests: `./gradlew connectedAndroidTest`
- Lint: `./gradlew lint`
- Assemble debug: `./gradlew assembleDebug`
- Install on device: `~/Library/Android/sdk/platform-tools/adb install -r app/build/outputs/apk/debug/app-debug.apk`
- Launch app: `~/Library/Android/sdk/platform-tools/adb shell am start -n com.cussou.autotiq.debug/com.cussou.autotiq.MainActivity`

## Testing Changes
**CRITICAL**: After making code changes, ALWAYS run these commands to build, install, and launch the app:
```bash
./gradlew assembleDebug && ~/Library/Android/sdk/platform-tools/adb install -r app/build/outputs/apk/debug/app-debug.apk && ~/Library/Android/sdk/platform-tools/adb shell am start -n com.cussou.autotiq.debug/com.cussou.autotiq.MainActivity
```
This ensures the user can immediately test the changes on their device.

## Architecture
Clean Architecture with 3 layers: **domain** (pure Kotlin), **data** (Android), **app** (UI)
- **Domain**: Business logic for map points, proximity detection, settings (no Android dependencies)
- **Data**: Repository implementations, Room database (points, proximity states), DataStore (settings)
- **App**: ViewModels (Hilt), Compose UI, OpenStreetMap integration, WorkManager background service

## Code Style
- **Language**: Kotlin with coroutines/Flow for async operations
- **Imports**: Group by (android, androidx, third-party, domain, data, ui), alphabetically sorted
- **Formatting**: 4 spaces indentation, 120 char line limit, trailing commas for multi-line
- **Types**: Explicit return types for public functions, type inference for local variables
- **Naming**: CamelCase for classes, camelCase for functions/variables, UPPER_SNAKE_CASE for constants
- **Nullability**: Prefer non-null types, use `?` explicitly when needed
- **Data classes**: Use for models/DTOs, implement mapping functions in separate mapper files
- **Sealed interfaces**: For UI states and navigation, prefer over sealed classes

## Error Handling
- Use `Result<T>` sealed class (Success/Error/Loading) for domain layer operations
- Catch exceptions in repository layer, never let them bubble to UI
- Display user-friendly error messages in UI, log technical details

## Dependency Injection
- Hilt for DI, annotate Application class with `@HiltAndroidApp`, Activity with `@AndroidEntryPoint`
- ViewModels with `@HiltViewModel`, inject use cases via constructor
- Provide dependencies in modules under `di/` package: DatabaseModule, AppModule
- Use `@HiltWorker` for WorkManager workers

## Location & Maps
- OpenStreetMap via osmdroid for map display
- Google Play Services Location for GPS access
- WorkManager for periodic background location checks
- Permissions: FINE_LOCATION, COARSE_LOCATION, BACKGROUND_LOCATION, VIBRATE

## Background Service
- Geofencing is the primary detection: GeofenceManager registers ENTER+EXIT geofences, GeofenceBroadcastReceiver alerts on ENTER and resets the proximity state on EXIT (never skip the EXIT handling, or alerts stop after the first trigger)
- Settings DataStore: always use `Context.settingsDataStore` (data module); never declare another `preferencesDataStore(name = "settings")`
- Diagnostic log (Room `event_log`, Settings → Advanced options, off by default): record meaningful background decisions and their context through `EventLogRepository` (`context.eventLog()` outside Hilt); it writes nothing while disabled and must never throw
- BootReceiver restores geofences and the worker on boot and after an app update (`MY_PACKAGE_REPLACED`)
- Android "Pause app activity if unused" must be off for the app, otherwise Android cancels geofences and work after weeks without opening it
- The Play Store build cannot be replaced by a debug APK (different signature): never uninstall it on the user's phone (it erases the zones). The debug build has the id `com.cussou.autotiq.debug` ("AutoTiq Debug") and installs next to it; otherwise test on an emulator, see DEVELOPMENT.md
- LocationCheckWorker runs periodically based on user settings (seconds, not minutes)
- For intervals < 900s: Uses OneTimeWorkRequest with auto-rescheduling (WorkManager PeriodicWork min is 15min)
- Checks proximity to all saved points using Haversine formula (pure Kotlin, no Android deps in domain)
- Launches Fairtiq app (`com.fairtiq.android`) and vibrates when entering a zone
- Tracks proximity state per point in Room to avoid repeated triggers (outside → inside only); the worker only resets a zone to outside when `distance - accuracy > radius`
- Anti-bounce (`AlertDebounce`, on by default): no new alert for a zone within the configured delay (default 30 min) of its `lastAlertAt`; always preserve `lastAlertAt` when writing a proximity state
- A failed geofence registration is retried once, then by every worker run (`GeofenceManager.isRegistrationPending`)

## Testing
- Unit tests in `domain/` use JUnit + MockK, coroutines test with `kotlinx-coroutines-test` and `runTest`
- Repository tests mock DAO, verify mapping and error handling
- ViewModel tests use Turbine for Flow testing, verify state transitions
- Test naming: Use backticks for descriptive names (e.g., `` `invoke creates point with correct coordinates` ``)
- Structure: Given/When/Then comments for clarity

## Debugging
- Diagnostic log in the app: enable it in Settings → Advanced options, then "Send to developer" or share from the log screen
- Geofence logs: `~/Library/Android/sdk/platform-tools/adb logcat | grep -E "(GeofenceManager|GeofenceReceiver|GeofenceHelper)"`
- With several adb targets (emulator + phone) always pass `-s <serial>`; do not run test commands against the user's phone
- View Worker logs: `~/Library/Android/sdk/platform-tools/adb logcat | grep LocationCheckWorker`
- Check devices: `~/Library/Android/sdk/platform-tools/adb devices`
- Launch app: `~/Library/Android/sdk/platform-tools/adb shell am start -n com.cussou.autotiq.debug/com.cussou.autotiq.MainActivity`

## Scripts Organization

All automation scripts are organized in the `scripts/` directory by usage category.
See `scripts/README.md` for detailed documentation.

**Directory Structure:**
```
scripts/
├── build/          # Build and release scripts
├── deploy/         # Deployment scripts
├── dev/            # Development and debugging tools
└── docs/           # Documentation generation
```

**Common Scripts:**
- Build release: `./scripts/buil./scripts/build/build-play-store.sh`
- Create release: `./scripts/buil./scripts/build/create-release.sh [patch|minor|major]`
- Deploy privacy policy: `./scripts/deplo./scripts/deploy/deploy-privacy-policy.sh`
- Monitor memory: `./scripts/de./scripts/dev/monitor-memory.sh`
- Generate diagrams: `./scripts/doc./scripts/docs/generate-diagrams.sh`

**Note**: All scripts must be run from the project root directory.

## Privacy Policy Deployment
**IMPORTANT**: The privacy policy must be updated and deployed for each new release.

**Quick Deployment:**
```bash
./scripts/deploy/deploy-privacy-policy.sh
```

**Setup** (first time only):
```bash
# Copy .env.example to .env and customize with your VPS settings
cp .env.example .env
# Edit .env with your VPS_USER (SSH username)
```

**What it does:**
- Loads VPS configuration from `.env` file
- Extracts version from `app/build.gradle.kts`
- Updates date to current date in HTML
- Updates version number in HTML
- Deploys to VPS via scp
- Verifies HTTPS access

**Manual Deployment** (if script fails):
```bash
# Update variables from your .env file
scp docs/privacy-policy.html $VPS_USER@$VPS_HOST:$VPS_PATH/index.html
curl -I $PRIVACY_POLICY_URL
```

**Location:**
- Source: `docs/privacy-policy.html`
- Configuration: `.env` file (copy from `.env.example`)
- Live URL: Configured in `.env` as `PRIVACY_POLICY_URL`

**When to Deploy:**
- ✅ Before submitting new version to Play Console
- ✅ When privacy policy content changes
- ✅ When app version changes

## Play Console Release Notes
**WHEN REQUESTED**: Generate Play Console release notes by analyzing git commits.

**Process:**
1. Analyze commits since last tag/release
2. Filter for USER-RELEVANT changes only:
   - ✅ Include: `feat(ui)`, `feat(map)`, `feat(settings)`, `fix(map)`, `fix(gps)`, `fix(notification)`, `perf(map)`, `perf(worker)`
   - ❌ Exclude: `fix(ci)`, `fix(build)`, `fix(workflow)`, `chore()`, `docs()`, `refactor()`, `test()`
3. If no user-relevant commits found, use generic message

**Output Format** (all 9 Play Console languages, in the console's order, one block per language):
```xml
<en-US>
[English release notes - translate commit messages to user-friendly descriptions]
</en-US>
<cs-CZ>
[Czech translation]
</cs-CZ>
<de-DE>
[German translation]
</de-DE>
<es-ES>
[Spanish translation]
</es-ES>
<fr-FR>
[French translation]
</fr-FR>
<it-IT>
[Italian translation]
</it-IT>
<no-NO>
[Norwegian translation - Play Console uses no-NO, not nb-NO]
</no-NO>
<pt-PT>
[Portuguese (Portugal) translation]
</pt-PT>
<sv-SE>
[Swedish translation]
</sv-SE>
```

**Notes**:
- Norwegian language code is `<no-NO>` on Play Console, even though the app uses `values-nb/` (Bokmål) for Android resources.
- Name screens and options exactly as the app's `strings.xml` does in each language (e.g. "Settings → Advanced options" → fr "Paramètres → Options avancées").
- Also write the notes to `~/tmp/notes.txt` so they can be pasted without copying from the terminal.

**Translation Guidelines:**
- Write natural, user-friendly descriptions (not literal commit translations)
- Focus on benefits to the user, not technical implementation
- Use simple, clear language
- Keep it concise (2-5 bullet points max)

**Examples:**

Good:
```
<en-US>
• Faster map loading when opening the app
• Fixed issue where notifications weren't showing
• Improved GPS accuracy in urban areas
</en-US>
```

Bad (too technical):
```
<en-US>
• perf(map): use FusedLocationProviderClient.lastLocation for instant cached location
• fix(notification): add missing notification channel configuration
```

**Fallback (no user-relevant changes):**
```xml
<en-US>
Bug fixes and performance improvements.
</en-US>
<cs-CZ>
Opravy chyb a zlepšení výkonu.
</cs-CZ>
<de-DE>
Fehlerbehebungen und Leistungsverbesserungen.
</de-DE>
<es-ES>
Corrección de errores y mejoras de rendimiento.
</es-ES>
<fr-FR>
Corrections de bugs et améliorations de performance.
</fr-FR>
<it-IT>
Correzioni di bug e miglioramenti delle prestazioni.
</it-IT>
<no-NO>
Feilrettinger og ytelsesforbedringer.
</no-NO>
<pt-PT>
Correções de erros e melhorias de desempenho.
</pt-PT>
<sv-SE>
Buggfixar och prestandaförbättringar.
</sv-SE>
```
