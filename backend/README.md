# PhotoHunter API backend

FastAPI aggregation service. Configure credentials as server environment variables; never put API secrets in the Android APK or Git.

## Run locally

    cd backend
    python -m venv .venv
    source .venv/bin/activate
    pip install -r requirements.txt
    uvicorn app.main:app --reload

Endpoints:
- GET /health
- GET /v1/providers
- GET /v1/search?q=cat&source=wikimedia

Provider limitations:
- Wikimedia: public Commons file search.
- X: recent search with an X API bearer token and an eligible access tier; only photo media are returned.
- VK: photos.search with a permitted VK access token; available fields and results depend on token scope and API policy.
- Facebook: reads uploaded photos for one configured Page using a Page access token and required Meta permissions. It does not implement a global Facebook photo search.
- Instagram: the official Graph API does not offer unrestricted global keyword search of all public accounts. Integration must be scoped to authorized professional accounts/media after Meta app review and account linking.

This is an integration scaffold, not a claim that all provider credentials or Meta app approvals are already available. Validate endpoints against the API version and app permissions approved for the deployed app. Do not use it to access private content or bypass platform controls.
