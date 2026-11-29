# NavTasks — следующие действия

## 1.3.0 Beta2 / Recovery351
- Beta2/code350: `feature/navtasks-1.3.0-beta2-auto-biometric`, SHA 16eb012c35ed7f233161d95be30aedc3c3788f53, [CI](https://github.com/sergbokarev95-arch/NavTasks/actions/runs/46273938304) in_progress. Auto biometric prompt on entering the locked certificate screen or resuming after an unlocked session backgrounds. Ordinary unlock requests setConfirmationRequired(false); enabling/disabling lock still requires explicit authentication. Strong biometrics/device credential unchanged. One pending auto request consumed before prompt; cancel/failure remains locked with deliberate retry, stale callbacks invalidated on exit. OEM may enforce explicit confirmation; device QA pending. Backup `backup/navtasks-1.3.0-beta1-before-auto-biometric`.
- Recovery351: `qa/navtasks-1.2.0-recovery-code351-for-beta2`, SHA 37a2298459b07a4b73a39cec18f9d8b21fbc3e40, [CI](https://github.com/sergbokarev95-arch/NavTasks/actions/runs/46273940680) in_progress. Stable 1.2.0 logic unchanged, code bumped. Certificate files inaccessible in recovery UI.
- Stable OTA 1.2.0/code346 untouched.
- Verify complete JVM tests, signed APKs, original signer, version, release assets/digests, both exact CI runs. No duplicate builds.
- Device QA: face automatic entry without redundant confirmation if OEM permits, fingerprint, cancellation/retry, background reentry, disabled lock, change lock and PIN fallback, protected archive and profile isolation. Never use actual passports for QA. Stable OTA stays unchanged until owner approval. Future codes >351.
