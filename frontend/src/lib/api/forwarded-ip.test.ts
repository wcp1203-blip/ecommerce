import { describe, expect, it } from "vitest";

import { backendRequestHeaders, CLIENT_IP_HEADER, clientIpFrom, PROXY_SECRET_HEADER } from "./forwarded-ip";

const SECRET = "s".repeat(64);

describe("clientIpFrom", () => {
  it("優先用 x-real-ip", () => {
    expect(clientIpFrom(new Headers({ "x-real-ip": "198.51.100.7", "x-forwarded-for": "203.0.113.1" }))).toBe(
      "198.51.100.7",
    );
  });

  it("沒有 x-real-ip 時用 x-forwarded-for 的第一個", () => {
    expect(clientIpFrom(new Headers({ "x-forwarded-for": " 203.0.113.1 , 10.0.0.1" }))).toBe("203.0.113.1");
  });

  it("都沒有回 null", () => {
    expect(clientIpFrom(new Headers())).toBeNull();
    expect(clientIpFrom(new Headers({ "x-real-ip": "  " }))).toBeNull();
  });
});

describe("backendRequestHeaders", () => {
  it("帶上使用者 IP 和密鑰，其他 header 保留", () => {
    const headers = backendRequestHeaders(
      new Headers({ "x-real-ip": "198.51.100.7", cookie: "SESSION=abc", "x-xsrf-token": "t" }),
      SECRET,
    );
    expect(headers.get(CLIENT_IP_HEADER)).toBe("198.51.100.7");
    expect(headers.get(PROXY_SECRET_HEADER)).toBe(SECRET);
    expect(headers.get("cookie")).toBe("SESSION=abc");
    expect(headers.get("x-xsrf-token")).toBe("t");
  });

  it("使用者自己帶的 IP、密鑰 header 會被蓋掉", () => {
    const headers = backendRequestHeaders(
      new Headers({ "x-real-ip": "198.51.100.7", [CLIENT_IP_HEADER]: "1.1.1.1", [PROXY_SECRET_HEADER]: "guess" }),
      SECRET,
    );
    expect(headers.get(CLIENT_IP_HEADER)).toBe("198.51.100.7");
    expect(headers.get(PROXY_SECRET_HEADER)).toBe(SECRET);
  });

  it("沒設密鑰時：刪掉使用者帶的 header，也不帶 IP", () => {
    const headers = backendRequestHeaders(
      new Headers({ "x-real-ip": "198.51.100.7", [CLIENT_IP_HEADER]: "1.1.1.1", [PROXY_SECRET_HEADER]: "guess" }),
      undefined,
    );
    expect(headers.has(CLIENT_IP_HEADER)).toBe(false);
    expect(headers.has(PROXY_SECRET_HEADER)).toBe(false);
  });

  it("取不到使用者 IP 時不帶密鑰", () => {
    const headers = backendRequestHeaders(new Headers(), SECRET);
    expect(headers.has(CLIENT_IP_HEADER)).toBe(false);
    expect(headers.has(PROXY_SECRET_HEADER)).toBe(false);
  });
});
