# Additional Technical Documentation

Technical references and module guides for **MRX Music** (`com.mrx.music`) · Copyright © 2026 MD ELFIE. All rights reserved.

## Architecture & Core Modules
- [System Architecture](ARCHITECTURE.md): Module boundaries (`:app`, `:shared`, `:sharedUi`, `:tv`, `:wearos`, `native/`, `backend/`, `web/`).
- [Listen Together & v1 API Backend](backend/README.md): Synchronized WebSocket parties, listening streaks, and APK update endpoints.
- [API Documentation](API_DOCUMENTATION.md): REST, WebSocket, and Memory MCP JSON-RPC 2.0 tool schemas.
- [Lyrics Translation Pipeline](docs/LYRICS_TRANSLATION.md): On-demand translation, timing projection, and Liquid Glass transitions.

## Quality, Storage & Release
- [Feature Inventory](FEATURE_INVENTORY.md): Compatibility matrix across Android, Android TV, Wear OS, Web, and Backend.
- [Test Report](TEST_REPORT.md): Verified CI unit tests, Web Vitest checks, Go backend checks, and local hardware blockers.
- [Storage & Optimization Audit](STORAGE_AUDIT.md): Disk space breakdown and safe Recycle Bin cleanup candidates.
- [Release Notes](RELEASE_NOTES.md): Changelog for MRX Music v1.10.1 (`versionCode 43`).
