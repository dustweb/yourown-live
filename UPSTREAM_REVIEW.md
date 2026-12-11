# Upstream review policy

The Android client is independently maintained. The historical `upstream-main` branch is a fixed reference snapshot, not an automatically advancing mirror.

The scheduled **Review upstream changes** workflow fetches upstream Git objects read-only, compares the snapshot against upstream main, and uploads a report covering native-playback-relevant source changes and excluded workflow files. It never checks out upstream code, pushes refs, imports upstream Actions, or uses a token with workflow-write permissions. An upstream history rewrite is reported as requiring manual review.

Review protocol, stream extraction, login compatibility, danmaku and other Android-relevant changes before selectively porting them. Desktop UI, Electron, macOS/Windows packaging, casting infrastructure and CI changes are not automatically merged. A report may include already reviewed changes because the reference snapshot remains deliberately fixed; it is not a claim that every reported file needs porting.

The separate Android CI and Release workflow retains its exact-candidate-commit, signature, runtime, upgrade and physical-device approval requirements.
