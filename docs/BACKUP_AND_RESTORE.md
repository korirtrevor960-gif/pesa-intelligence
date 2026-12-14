# Backup and restore

- **Settings > Export and backup > Backup to file** makes one encrypted file (AES-256-GCM, key from your passphrase via PBKDF2, 210,000 rounds). Save it somewhere off the phone.
- The passphrase is never stored. **A lost passphrase means the backup cannot be opened.**
- **Restore** replaces everything on the phone. A wrong passphrase or damaged file changes nothing.
- Not included: webhook secrets and sign-in tokens. Restored webhooks are switched off until you re-enter secrets and turn them on.
- With a server connected, the same encrypted file can be uploaded and downloaded; the server only stores ciphertext.
- Android's own app-data backup is disabled on purpose.
