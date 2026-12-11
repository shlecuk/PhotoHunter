# PhotoHunter API integration plan

## Provider contracts

All providers normalize into the Android Photo model: id, source, title, thumbnail_url, image_url, author, post_url, created_at, license, downloadable.

## Current backend implementation

- Wikimedia Commons: public MediaWiki API, MIME-filtered to image files.
- X: official recent-search endpoint, query requires images, photo media only, bearer token stored server-side.
- VK: official photos.search method, access token stored server-side.
- Facebook: official Graph API Page photos edge for a configured Page and Page token. This is Page-scoped, not global search.
- Instagram: intentionally reports unsupported global search. Next step is OAuth for an authorized Instagram professional account and retrieval of that account's own media, subject to Meta review and permissions.

## Required credentials and approvals

1. X Developer project and bearer token with recent-search access.
2. VK application and a token with permitted photo access.
3. Meta Developer app, Facebook Login, Page access token, pages_read_engagement and pages_show_list; Page Public Content Access may be required for public Page content.
4. Instagram professional account linked to a Facebook Page, OAuth flow, and approved Instagram Graph API permissions.

All credentials belong in backend environment variables or a secrets manager. Never embed them in the Android app, commit them to Git, or ask users to paste passwords into PhotoHunter.

## Delivery order

1. Deploy backend and verify Wikimedia.
2. Configure VK token and verify photos.search.
3. Configure X token and verify recent image posts.
4. Configure Facebook Page token and verify Page-owned photos.
5. Implement Instagram professional-account OAuth and account-scoped media.
6. Connect Android search to /v1/search and show provider availability from /v1/providers.
7. Add per-provider pagination, caching, attribution, and download-policy handling.

## Important product limitation

There is no official single API that provides unrestricted search across all Facebook, Instagram, VK, and X user photos. Search scope is determined by each platform's access model, user consent, app review, API tier, and content permissions.
