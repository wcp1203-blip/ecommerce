"""每 3 天整理一次進度，留言到「自動進度提醒」issue 並送到 Discord。

只用 Python 標準函式庫，不需要安裝套件。

環境變數：
  GITHUB_TOKEN         必要。workflow 的 token（issues: write）
  GITHUB_REPOSITORY    必要。例如 wcp1203-blip/ecommerce
  REMINDER_ISSUE       必要。接收留言的 issue 編號
  DISCORD_WEBHOOK_URL  選用。沒設就只留言到 GitHub
  FORCE                選用。設成 true 就不管「每 3 天」直接跑（手動觸發用）

「每 3 天」怎麼判斷：看 issue 上一則提醒是哪一天（台灣時間）留的，滿 3 天才再留。
GitHub 的排程常常延遲好幾個小時，甚至跨過台灣的午夜，
所以不能用「今天是第幾天」來算，否則會重複發或漏發。
  DRY_RUN              選用。設成 true 只印出內容，不留言也不送 Discord
"""

import json
import os
import sys
import urllib.request
from datetime import datetime, timedelta, timezone

# 「負責：X」標籤 → GitHub 帳號。None 代表這個人還不在 repo 裡，只寫名字、無法通知。
PEOPLE = {
    "潘": "wcp1203-blip",
    "甫": "fcd5",
    "張": "zjahseh",
    "shy": None,
}
ALL_LABEL = "全員"
LABEL_PREFIX = "負責："

STALE_DAYS = 7  # issue 超過幾天沒更新算「太久沒動」
REVIEW_WAIT_DAYS = 2  # PR 等 review 超過幾天要提醒
EVERY_N_DAYS = 3
TAIPEI = timezone(timedelta(hours=8))
TITLE = "## 📋 進度提醒"  # 每則提醒的第一行，用來找出上一則提醒

API = "https://api.github.com"


def env(name, default=None):
    value = os.environ.get(name, default)
    if value is None:
        sys.exit(f"缺少環境變數 {name}")
    return value


def request(method, url, token, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("Authorization", f"Bearer {token}")
    req.add_header("X-GitHub-Api-Version", "2022-11-28")
    if data is not None:
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, timeout=30) as resp:
        raw = resp.read()
        return json.loads(raw) if raw else None


def get_all(path, token):
    """依序讀完所有分頁。"""
    items, page = [], 1
    while True:
        sep = "&" if "?" in path else "?"
        batch = request("GET", f"{API}{path}{sep}per_page=100&page={page}", token)
        items.extend(batch)
        if len(batch) < 100:
            return items
        page += 1


def parse_time(value):
    return datetime.fromisoformat(value.replace("Z", "+00:00"))


def owners(labels):
    """從標籤找出負責的人；「負責：全員」代表每個人。"""
    names = [l["name"][len(LABEL_PREFIX):] for l in labels if l["name"].startswith(LABEL_PREFIX)]
    if ALL_LABEL in names:
        return list(PEOPLE)
    return [n for n in names if n in PEOPLE]


def mention(name):
    login = PEOPLE.get(name)
    return f"@{login}" if login else "（還不在 repo，無法通知）"


def build_report(repo, token, now):
    today = now.astimezone(TAIPEI).date()
    reminder_issue = int(env("REMINDER_ISSUE"))

    issues = [
        i
        for i in get_all(f"/repos/{repo}/issues?state=open", token)
        if "pull_request" not in i and i["number"] != reminder_issue
    ]
    pulls = get_all(f"/repos/{repo}/pulls?state=open", token)

    # milestone 截止日：GitHub 只存日期，當天（台灣時間）結束才算逾期
    open_milestones = get_all(f"/repos/{repo}/milestones?state=open", token)
    due = {
        m["number"]: parse_time(m["due_on"]).date()
        for m in open_milestones
        if m.get("due_on")
    }
    upcoming = sorted(d for d in due.values() if d >= today)
    current_due = upcoming[0] if upcoming else None

    per_person = {name: {"overdue": [], "current": []} for name in PEOPLE}
    for issue in issues:
        milestone = issue.get("milestone")
        if not milestone or milestone["number"] not in due:
            continue
        issue_due = due[milestone["number"]]
        if issue_due < today:
            bucket = "overdue"
        elif issue_due == current_due:
            bucket = "current"
        else:
            continue
        idle = (now - parse_time(issue["updated_at"])).days
        line = f"#{issue['number']} {issue['title']}（{milestone['title']}，截止 {issue_due:%m/%d}）"
        if idle >= STALE_DAYS:
            line += f" 💤 {idle} 天沒更新"
        for name in owners(issue["labels"]):
            per_person[name][bucket].append(line)

    waiting_prs = []
    for pr in pulls:
        if pr["draft"]:
            continue
        waited = (now - parse_time(pr["created_at"])).days
        if waited < REVIEW_WAIT_DAYS:
            continue
        author = pr["user"]["login"]
        is_bot = pr["user"]["type"] == "Bot"
        who = "Dependabot" if is_bot else f"@{author}"
        waiting_prs.append(f"#{pr['number']} {pr['title']}（{who}，開了 {waited} 天）")

    # ---- GitHub 留言 ----
    lines = [f"{TITLE} {today:%Y/%m/%d}", ""]
    if current_due:
        lines.append(f"目前這一期的截止日是 **{current_due:%m/%d}**（還有 {(current_due - today).days} 天）。")
        lines.append("")

    summary = []  # 給 Discord 的精簡版
    for name, buckets in per_person.items():
        overdue, current = buckets["overdue"], buckets["current"]
        if not overdue and not current:
            continue
        lines.append(f"### {name} {mention(name)}")
        if overdue:
            lines.append(f"🔴 **逾期 {len(overdue)} 張**")
            lines += [f"- {l}" for l in overdue]
        if current:
            lines.append(f"🟡 **這一期 {len(current)} 張**")
            lines += [f"- {l}" for l in current]
        lines.append("")
        summary.append(f"**{name}**：逾期 {len(overdue)}、這一期 {len(current)}")

    if waiting_prs:
        lines.append(f"### 👀 等 review 超過 {REVIEW_WAIT_DAYS} 天的 PR")
        lines.append("有空的人請幫忙 review（不能核准自己的 PR）。")
        lines += [f"- {l}" for l in waiting_prs]
        lines.append("")
        summary.append(f"**等 review 的 PR**：{len(waiting_prs)} 個")

    if not summary:
        lines.append("🎉 沒有逾期或這一期待辦的 issue，也沒有卡住的 PR。")
        summary.append("🎉 目前沒有逾期或卡住的工作")

    lines.append("---")
    lines.append("做完的 issue 記得關掉（PR 說明寫 `Closes #編號`）；已經在做但還沒完成的，留一句進度就不會被標 💤。")
    return "\n".join(lines), summary, today


def last_reminder_date(repo, token, issue_number):
    """上一則自動提醒是哪一天（台灣時間）留的；還沒留過就回傳 None。"""
    comments = get_all(f"/repos/{repo}/issues/{issue_number}/comments", token)
    dates = [
        parse_time(c["created_at"]).astimezone(TAIPEI).date()
        for c in comments
        if c["user"]["type"] == "Bot" and c["body"].startswith(TITLE)
    ]
    return max(dates, default=None)


def is_due(today, last):
    """距離上一則提醒滿 EVERY_N_DAYS 天（或從來沒提醒過）才要提醒。"""
    return last is None or (today - last).days >= EVERY_N_DAYS


def main():
    now = datetime.now(timezone.utc)
    force = os.environ.get("FORCE", "").lower() == "true"
    dry_run = os.environ.get("DRY_RUN", "").lower() == "true"

    repo = env("GITHUB_REPOSITORY")
    token = env("GITHUB_TOKEN")

    # 排程每天跑，由這裡決定今天要不要提醒（原因見檔案開頭）
    if not force:
        today = now.astimezone(TAIPEI).date()
        last = last_reminder_date(repo, token, int(env("REMINDER_ISSUE")))
        if not is_due(today, last):
            print(f"上一則提醒是 {last}，還不到 {EVERY_N_DAYS} 天，跳過。")
            return
        print(f"上一則提醒是 {last}，今天 {today} 要提醒。")

    body, summary, today = build_report(repo, token, now)
    print(body)

    if dry_run:
        print("\n[DRY_RUN] Discord 摘要：\n" + "\n".join(summary))
        return

    issue_number = int(env("REMINDER_ISSUE"))
    comment = request(
        "POST", f"{API}/repos/{repo}/issues/{issue_number}/comments", token, {"body": body}
    )
    print(f"已留言：{comment['html_url']}")

    webhook = os.environ.get("DISCORD_WEBHOOK_URL")
    if webhook:
        text = f"📋 **進度提醒 {today:%m/%d}**\n" + "\n".join(summary) + f"\n詳細清單：{comment['html_url']}"
        req = urllib.request.Request(
            webhook,
            data=json.dumps({"content": text[:1900], "allowed_mentions": {"parse": []}}).encode(),
            method="POST",
            headers={"Content-Type": "application/json", "User-Agent": "progress-reminder"},
        )
        urllib.request.urlopen(req, timeout=30).close()
        print("已送到 Discord")
    else:
        print("沒有設定 DISCORD_WEBHOOK_URL，略過 Discord。")


if __name__ == "__main__":
    main()
