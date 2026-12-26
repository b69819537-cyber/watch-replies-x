// Serves the static download page and the two files from assets.
// Also answers /latest.json, which the Android app reads to update the watch app and itself
// (the static asset upload skips .json files, so this route serves it directly).
const LATEST = {
  "name": "watch-replies-x",
  "version": 5,
  "url": "watch-replies-x.wp2app",
  "sha256": "751378265e495359b107846e95113b0d25ee439f73ebf23d51f881be62e1df99",
  "size": 130232,
  "phone": {
    "version": 7,
    "url": "watch-replies-x-phone.apk",
    "sha256": "779a6d5b38671803b1767b6ee389e209eca9ec6cfa974c26327efa3327393bb1",
    "size": 1189310,
  },
};

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/latest.json") {
      return new Response(JSON.stringify(LATEST) + "\n", {
        headers: {
          "content-type": "application/json; charset=utf-8",
          "cache-control": "no-store",
          "access-control-allow-origin": "*",
        },
      });
    }
    return env.ASSETS.fetch(request);
  },
};
