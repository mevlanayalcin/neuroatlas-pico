# Agentic Workflow

NeuroAtlas XR was planned and built by a chain of coding agents working over SSH on the `nirvana` build host. Nothing was built, tested or deployed on the developer laptop.

1. **Architect agent** studied the reference PICO projects, wrote the task plan with two features, and recorded the environment rules: Gradle offline on the build host, no Material dependencies, no emulator access for the implementation agents.
2. **Implementation agent, FEAT-001**
   - Scaffolded the Gradle project from a verified PICO Spatial SDK 6.2.8 template.
   - Wrote and deployed the Cloudflare Worker (`neuroatlas-ai`) and checked it live with `curl`.
   - Implemented the pure-Kotlin `NeuroEngine`, `NeuroStore`, `NeuroCopilotClient` and the first 31 JUnit tests.
3. **Implementation agent, FEAT-002**
   - Wrote the pooled-entity 3D stage and volumetric container (`Neuro3DStage.kt`) and the planar workbench with its three Subwindows (`NeuroAtlasUI.kt`).
   - Extended the engine with scene helpers and their tests (36 tests at that point), wrote the docs, and ran the full clean build and the final checks.
4. **Review agent** read every source file, recomputed the highlight geometry from the atlas, called the live Worker and reported nine issues.
5. **Implementation agent, review fixes**
   - Moved the accent light placement into the engine with a test, put the halo shells and the lights on the focused lobe in every mode, and added per-hemisphere BOLD data to the copilot payload.
   - Closed the materials on scene disposal, stopped the pulse clock when no pulse moves, labelled each copilot answer with the request it belongs to, and made the Worker report fixed fallback codes behind a rate limit binding.
   - Added Worker tests and extended the engine suite.
6. **Review agent, second pass** approved the build and listed open items. One was a port audit figure that added the whole pulse pool to the whole halo pool, although no lobe selection enables both in full.
7. **Implementation agent, second review follow-up** added `NeuroEngine.enabledPoolEntities`, which returns the entities the stage enables for each lobe and mode, made the audit quote the busiest state the scene can reach, and brought the engine suite to 38 tests.

## Findings recorded along the way

- Cloudflare has deprecated the `@cf/meta/llama-3.1-8b-instruct` alias (AiError 5028). The Worker uses `@cf/meta/llama-3.3-70b-instruct-fp8-fast` as its only model and falls back to a deterministic clinical brief.
- The midbrain, pons and medulla existed twice in the engine: as midline spheres and as axis segments. The 3D stage draws them once, as a cylinder and two capsules, and a unit test checks that exactly those three spheres are skipped.
- The first pool constants had headroom and did not count the glass twin spheres of Connectome mode. They are now exact (228 entities, 5 meshes), and a unit test keeps them equal to what the atlas needs.
- The port metrics first summed every pool as if all were visible together. A second version described Connectome mode but still added the full pulse pool to the full halo pool, which no lobe selection enables together. They now describe the busiest state the scene can reach (Connectome mode with the Frontal lobe focused: 135 enabled entities in 23 mesh and material batches), taken from an engine function that repeats what the stage enables, and are labeled as modeled estimates wherever they appear.
- A halo placed as one sphere around a lobe centroid would have swallowed the neighbouring lobes (the left frontal cluster has a 61 mm bounding radius in an atlas whose half-width is about 72 mm). Halos are thin shells around each gyrus of the focused lobe instead.
- The accent light was first aimed through the bilateral lobe centroid. For the temporal lobes that centroid lies on the midline near the brain centre, so the light ended up under the brainstem. The engine now aims one light per hemisphere cluster, and a unit test checks for all six regions that the focused lobe is the structure nearest to its light.
- The fMRI copilot question asked for lateralisation while the payload carried one peak z-score, and the model guessed. The payload now carries the left and right z-scores, the laterality index and the neural latency, and the Worker prompt tells the model to say when a value was not supplied.
- The Workers Rate Limiting binding is approximate. In live checks it limited 49 of 120 requests sent within 12 seconds, and none of a 24 request burst or of a slow stream of one request every two seconds. It is documented as a guard against large floods, not a strict quota.
- PICO API calls were limited to patterns already present in the reference projects or to signatures confirmed with `javap` against the SDK artifacts, because the implementation agents had no emulator.

## What was verified, and how

- **Unit tests:** 38 JUnit 4 tests of the engine (anatomy, symmetry, tracts, conduction delay, BOLD statistics, heat ramp, port metric ratios, pool sizes, enabled entities per lobe and mode, halo assignment, accent light placement, scene math, copilot payload, offline copilot brief), 0 failures.
- **Worker tests:** 12 `node --test` cases that run the Worker's fetch handler with stubbed bindings, 0 failures.
- **Build:** `./gradlew clean testDebugUnitTest assembleDebug --no-daemon --offline` ends with BUILD SUCCESSFUL and produces the debug APK.
- **Live HTTP checks:** `GET /health` and `POST /api/neuro-copilot` on the deployed Worker returned HTTP 200 with valid JSON.
- **Static scans:** no Material import or dependency declaration in the project sources or Gradle files, and no hardcoded credential. The debug classpath does carry `androidx.compose.material:material:1.0.0` transitively through `androidx.compose.ui:ui-tooling`; nothing in the project uses it.

The rendered scene was not looked at by these agents. Emulator QA, screenshots, video and publication are handled by the project coordinator afterwards.

## Runtime agent loop

The Copilot subwindow sends the computed lobe, tract and BOLD telemetry (both hemispheres, laterality index, neural latency) to the Worker. The Worker prompts the 70B Llama 3.3 model to answer only from that telemetry and treats the telemetry and question as data, not instructions. If the model fails, the Worker returns a deterministic brief built from the same numbers. If the network fails, the app shows its own offline brief.
