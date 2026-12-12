import { describe, test } from "node:test";
import assert from "node:assert/strict";
import { cdnUrl, isCdnHost, mediaId, progressiveUrl } from "../src/shared.ts";

// Misma matriz de seguridad que domain/.../MediaDownloadPolicyTest.kt.

describe("CDN allowlist", () => {
  test("acepta hosts CDN exactos y subdominios", () => {
    assert.ok(cdnUrl("https://scontent.cdninstagram.com/v/photo.jpg"));
    assert.ok(cdnUrl("https://cdninstagram.com/x"));
    assert.ok(cdnUrl("https://fbcdn.net/x"));
    assert.ok(cdnUrl("https://scontent.fbcdn.net/x"));
    assert.equal(isCdnHost("scontent.cdninstagram.com"), true);
  });

  test("rechaza sufijos engañosos, http, credenciales y puertos", () => {
    assert.equal(cdnUrl("https://evilcdninstagram.com/x"), null);
    assert.equal(cdnUrl("https://cdninstagram.com.evil.com/x"), null);
    assert.equal(cdnUrl("https://scontent.cdninstagram.com@evil.com/x"), null);
    assert.equal(cdnUrl("http://scontent.cdninstagram.com/x"), null);
    assert.equal(cdnUrl("https://scontent.cdninstagram.com:8080/x"), null);
    assert.equal(cdnUrl("https://www.instagram.com/x"), null);
    assert.equal(cdnUrl(""), null);
    assert.equal(cdnUrl(42), null);
  });
});

describe("progresivo vs manifiesto", () => {
  test("acepta MP4 progresivo con query", () => {
    assert.ok(progressiveUrl("https://scontent.cdninstagram.com/x/video.mp4?tok=1"));
  });

  test("rechaza manifiestos y segmentos, también codificados", () => {
    assert.equal(progressiveUrl("https://scontent.cdninstagram.com/x/manifest.mpd"), null);
    assert.equal(progressiveUrl("https://scontent.cdninstagram.com/x/playlist.m3u8"), null);
    assert.equal(progressiveUrl("https://scontent.cdninstagram.com/x/seg.m4s"), null);
    assert.equal(progressiveUrl("https://scontent.cdninstagram.com/x/playlist.m3u8%3Ftok=1"), null);
    assert.equal(progressiveUrl("https://scontent.cdninstagram.com/x/file%2empd"), null);
    assert.equal(progressiveUrl("https://scontent.cdninstagram.com/x/file%2empd%3Ftok=1"), null);
    assert.equal(progressiveUrl("https://scontent.cdninstagram.com/x/file%2empd%5C"), null);
    assert.equal(progressiveUrl("https://scontent.cdninstagram.com/x/seg.m4s%2F"), null);
  });
});

describe("mediaId", () => {
  test("normaliza enteros y cadenas con sufijo", () => {
    assert.equal(mediaId(123), "123");
    assert.equal(mediaId("123_456"), "123");
    assert.equal(mediaId("123"), "123");
    assert.equal(mediaId("abc"), null);
    assert.equal(mediaId(12.5), null);
    assert.equal(mediaId(null), null);
    assert.equal(mediaId("123_"), null);
  });
});
