# Privacy and deletion

**Grapsee Contacts stores the entries you create inside this app on this device.** It does not upload them to Grapsee. There are no analytics, remote profile photos, crash reporting SDKs, accounts or contact imports in this preview.

On Android the book lives under the application's private no-backup directory. The manifest disables app backup; it requests neither INTERNET nor the system address-book or call permissions. On iOS the book lives in the app’s Application Support directory, marked for exclusion from backup. Writes request complete file protection and replace the prior file atomically. A locked device can make the book unavailable until unlocked. These are platform protections, **not** a claim of end-to-end or separate application-level encryption.

Opening your phone or email app is optional. Only the number or email address you select is passed to the OS for that action. What the receiving app subsequently retains is controlled there. No entry is synchronized back. A system keyboard, device screenshot, or OS task-switcher image is outside this app's address-book storage; keep your device protected.

To remove one person, open their details, tap **Delete contact**, and confirm. On Android, clearing app data or uninstalling removes the app-owned file. On iOS, **Delete App**, rather than *Offload App*, removes app data. Deleting here does not remove data from another app you used, undo an email/call, or erase a prior copy outside the app. Device vendors, backup policies and operating-system restore behavior vary; keep the preview as a secondary address book, not your only copy. There is no export or account recovery service in this version.
