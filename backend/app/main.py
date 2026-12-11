from __future__ import annotations

import os
from typing import Any
from urllib.parse import quote

import httpx
from fastapi import FastAPI, HTTPException, Query
from pydantic import BaseModel

app = FastAPI(title="PhotoHunter API", version="0.2.0")
TIMEOUT = httpx.Timeout(20.0, connect=8.0)

class Photo(BaseModel):
    id: str
    source: str
    title: str | None = None
    thumbnail_url: str | None = None
    image_url: str | None = None
    author: str | None = None
    post_url: str | None = None
    created_at: str | None = None
    license: str | None = None
    downloadable: bool = False

class ProviderStatus(BaseModel):
    source: str
    configured: bool
    mode: str
    note: str

async def get_json(url: str, *, headers: dict[str, str] | None = None, params: dict[str, Any] | None = None) -> dict[str, Any]:
    async with httpx.AsyncClient(timeout=TIMEOUT, follow_redirects=True) as client:
        response = await client.get(url, headers=headers, params=params)
        if response.is_error:
            raise HTTPException(status_code=502, detail=f"Upstream API returned {response.status_code}")
        return response.json()

@app.get("/health")
async def health():
    return {"status": "ok", "service": "PhotoHunter API", "version": "0.2.0"}

@app.get("/v1/providers", response_model=list[ProviderStatus])
async def providers():
    return [
        ProviderStatus(source="wikimedia", configured=True, mode="public", note="Public Commons file search"),
        ProviderStatus(source="x", configured=bool(os.getenv("X_BEARER_TOKEN")), mode="recent-search", note="X API recent search; access tier and rate limits apply"),
        ProviderStatus(source="vk", configured=bool(os.getenv("VK_ACCESS_TOKEN")), mode="authorized-api", note="VK API photo search; account permissions apply"),
        ProviderStatus(source="instagram", configured=bool(os.getenv("META_ACCESS_TOKEN")), mode="professional-account-only", note="Instagram Graph API; no unrestricted global photo search"),
        ProviderStatus(source="facebook", configured=bool(os.getenv("META_ACCESS_TOKEN") and os.getenv("META_PAGE_ID")), mode="page-photos", note="Accessible Facebook Page photos only"),
    ]

@app.get("/v1/search", response_model=list[Photo])
async def search(q: str = Query(min_length=1, max_length=160), source: str = "all", limit: int = Query(24, ge=1, le=50)):
    wanted = {s.strip().lower() for s in source.split(",")}
    if "all" in wanted:
        wanted = {"wikimedia", "x", "vk", "instagram", "facebook"}
    tasks = []
    results: list[Photo] = []

    if "wikimedia" in wanted:
        data = await get_json("https://commons.wikimedia.org/w/api.php", params={
            "action":"query", "generator":"search", "gsrsearch":q, "gsrnamespace":6,
            "gsrlimit":str(min(limit, 50)), "prop":"imageinfo", "iiprop":"url|mime|extmetadata",
            "iiurlwidth":"640", "format":"json"
        }, headers={"User-Agent":"PhotoHunter/0.2 (photo search app)"})
        pages = (data.get("query") or {}).get("pages") or {}
        for page in pages.values():
            info = (page.get("imageinfo") or [{}])[0]
            mime = info.get("mime", "")
            if not mime.startswith("image/") or mime in {"image/svg+xml", "image/gif"}:
                continue
            meta = info.get("extmetadata") or {}
            results.append(Photo(
                id=f"wikimedia:{page.get('pageid')}", source="wikimedia", title=page.get("title"),
                thumbnail_url=info.get("thumburl") or info.get("url"), image_url=info.get("url"),
                author=(meta.get("Artist") or {}).get("value"),
                post_url="https://commons.wikimedia.org/wiki/" + quote((page.get("title") or "").replace(" ", "_")),
                license=(meta.get("LicenseShortName") or {}).get("value"), downloadable=bool(info.get("url"))
            ))

    if "x" in wanted:
        token = os.getenv("X_BEARER_TOKEN")
        if token:
            data = await get_json("https://api.x.com/2/tweets/search/recent", headers={"Authorization":f"Bearer {token}"}, params={
                "query":f"({q}) has:images -is:retweet", "max_results":str(max(10, min(limit, 100))),
                "expansions":"attachments.media_keys,author_id", "media.fields":"url,preview_image_url,type,alt_text",
                "tweet.fields":"created_at,author_id", "user.fields":"username,name"
            })
            media = {m["media_key"]:m for m in (data.get("includes") or {}).get("media", []) if m.get("type") == "photo"}
            users = {u["id"]:u for u in (data.get("includes") or {}).get("users", [])}
            for post in data.get("data", []):
                user = users.get(post.get("author_id"), {})
                for key in (post.get("attachments") or {}).get("media_keys", []):
                    m = media.get(key)
                    if not m: continue
                    url = m.get("url") or m.get("preview_image_url")
                    results.append(Photo(id=f"x:{post['id']}:{key}", source="x", title=m.get("alt_text"), thumbnail_url=url, image_url=url, author=user.get("username"), post_url=f"https://x.com/{user.get('username','i')}/status/{post['id']}", created_at=post.get("created_at"), downloadable=False))
        else:
            raise HTTPException(status_code=424, detail="X API is not configured on the server")

    if "vk" in wanted:
        token = os.getenv("VK_ACCESS_TOKEN")
        if token:
            data = await get_json("https://api.vk.com/method/photos.search", params={"q":q,"count":min(limit,200),"access_token":token,"v":os.getenv("VK_API_VERSION","5.199")})
            if data.get("error"):
                raise HTTPException(status_code=502, detail="VK API error: " + str(data["error"].get("error_msg","unknown")))
            for item in (data.get("response") or {}).get("items", []):
                sizes = item.get("sizes", [])
                best = max(sizes, key=lambda x:x.get("width",0)*x.get("height",0), default={})
                url = best.get("url")
                if not url: continue
                results.append(Photo(id=f"vk:{item.get('owner_id')}:{item.get('id')}", source="vk", title=item.get("text"), thumbnail_url=url, image_url=url, post_url=f"https://vk.com/photo{item.get('owner_id')}_{item.get('id')}", downloadable=True))
        else:
            raise HTTPException(status_code=424, detail="VK API is not configured on the server")

    # Instagram Graph API has no general keyword search across all public users.
    if "instagram" in wanted:
        raise HTTPException(status_code=501, detail="Instagram requires an authorized professional account and a known account/media scope; global search is not available through the official API")

    if "facebook" in wanted:
        token, page_id = os.getenv("META_ACCESS_TOKEN"), os.getenv("META_PAGE_ID")
        if not token or not page_id:
            raise HTTPException(status_code=424, detail="Facebook Page access is not configured on the server")
        version = os.getenv("META_GRAPH_VERSION", "v27.0")
        data = await get_json(f"https://graph.facebook.com/{version}/{page_id}/photos", params={"type":"uploaded","fields":"id,name,images,created_time,link","limit":min(limit,100),"access_token":token})
        for item in data.get("data", []):
            images = item.get("images", [])
            best = images[0] if images else {}
            url = best.get("source")
            if not url: continue
            # Facebook Page photo edge returns the Page's photos; query text cannot be applied server-side here.
            results.append(Photo(id=f"facebook:{item.get('id')}", source="facebook", title=item.get("name"), thumbnail_url=url, image_url=url, post_url=item.get("link"), created_at=item.get("created_time"), downloadable=False))

    return results[:limit]
