### DSU Sideloader v2.04 (9)

- Repository moved to https://github.com/osilvfe/dsu-sideloader
- Rebuilt with a new signing key
    - Installations signed with the previous key must be uninstalled and reinstalled
- CI migrated to current GitHub Actions runners
- In-app update channel now points to the new repository

### DSU Sideloader v2.03 (8)

- Always enforce "settings_dynamic_system" flag when possible.
    - May fix installation stuck for some devices
- Write installation script to ExternalFilesDir (only adb operation mode)
- Added developer options, enabled by doing multiple taps in application icon on about section, enables:
    - Full logcat logging (may help diagnose installation issues)
    - Disable storage checks (only for testing, not recommended)
- Added unlocked bootloader warning
- Other minor fixes and improvements

Read more at: https://github.com/osilvfe/dsu-sideloader/releases/tag/2.03
