/* ============================================================
   提权 tools — landing page config + light interactions.
   SINGLE SOURCE OF TRUTH: edit SITE_CONFIG below, then refresh.
   ============================================================ */

const SITE_CONFIG = {
  appName: "提权 tools",
  apkTitle: "提权 tools 安装包",

  version: "v0.35.2",
  releasedAt: "2026-12-19",
  apkSizeBytes: 2377712,
  apkUrl: "https://github.com/wanxuanzhi/tiquan-tools/releases/download/v0.35.2/root.apk",

  // 下载后用于核对；取 out/root.apk 的 sha256sum。
  sha256: "d77ed6c0986640892adfc3efe529879888d0101d65303739ab16368d425f5bc1",

  packageName: "com.dsh.perf.root",
  minAndroid: "Android 7.0 (API 24)",
  testedDevice: "Xiaomi 23127PN0CC · Android 16 · KernelSU 3.3.1",
  compatibility: "已在本机 Xiaomi 23127PN0CC · Android 16 · KernelSU 3.3.1 实测；其它机型请先在应用内查看环境自检与兼容矩阵，不保证所有设备。",

  // 正式仓库：页面作为可点击链接展示，指向 GitHub 仓库。
  repoUrl: "https://github.com/wanxuanzhi/tiquan-tools",

  // 替换位：首屏手机样机里的实机截图。保持竖屏比例（建议 1080×2214）。
  screenshot: "./assets/app-home.png",

  // 反馈窗口配置位：
  // feedbackEndpoint 例如 "https://formspree.io/f/xxxx"（POST JSON）
  // feedbackEmail    例如 "feedback@example.com"（打开邮件客户端）
  // 两者都留空时，反馈窗口只复制内容到剪贴板并明确说明未接入，不假装发送。
  feedbackEndpoint: "",
  feedbackEmail: ""
};

(function () {
  "use strict";

  const cfg = SITE_CONFIG;
  const reduceMotion = window.matchMedia
    && window.matchMedia("(prefers-reduced-motion: reduce)").matches;

  function formatBytes(bytes) {
    const n = Number(bytes);
    if (!isFinite(n) || n <= 0) return cfg.apkSizeBytes || "";
    return (n / 1048576).toFixed(2) + " MB";
  }

  function hydrateConfig() {
    document.querySelectorAll("[data-config]").forEach(function (el) {
      const key = el.getAttribute("data-config");
      if (key === "apkSize") {
        el.textContent = formatBytes(cfg.apkSizeBytes);
        el.title = String(cfg.apkSizeBytes) + " bytes";
        return;
      }
      if (Object.prototype.hasOwnProperty.call(cfg, key)) {
        el.textContent = String(cfg[key]);
      }
    });
    document.querySelectorAll("[data-config-href]").forEach(function (el) {
      const key = el.getAttribute("data-config-href");
      if (cfg[key]) el.setAttribute("href", cfg[key]);
    });
    document.querySelectorAll("[data-config-src]").forEach(function (el) {
      const key = el.getAttribute("data-config-src");
      if (cfg[key]) el.setAttribute("src", cfg[key]);
    });
  }

  async function copyText(text) {
    try {
      if (navigator.clipboard && window.isSecureContext) {
        await navigator.clipboard.writeText(text);
        return true;
      }
    } catch (err) { /* fall through to execCommand */ }
    try {
      const ta = document.createElement("textarea");
      ta.value = text;
      ta.setAttribute("readonly", "");
      ta.style.position = "fixed";
      ta.style.top = "-1000px";
      ta.style.opacity = "0";
      document.body.appendChild(ta);
      ta.select();
      ta.setSelectionRange(0, ta.value.length);
      const ok = document.execCommand("copy");
      ta.remove();
      return ok;
    } catch (err) {
      return false;
    }
  }

  function initCopySha() {
    const btn = document.getElementById("copy-sha");
    const valueEl = document.getElementById("sha-value");
    const status = document.getElementById("copy-status");
    if (!btn || !valueEl) return;
    const labelEl = btn.querySelector("span");
    let timer = 0;
    btn.addEventListener("click", async function () {
      const value = (valueEl.textContent || "").trim();
      const ok = await copyText(value);
      if (status) {
        status.textContent = ok
          ? "SHA-256 已复制；下载后请与本地文件核对。"
          : "复制失败，请手动选中 SHA-256 文本。";
        status.style.color = ok ? "" : "var(--orange)";
      }
      if (ok) {
        btn.classList.add("is-copied");
        if (labelEl) labelEl.textContent = "已复制";
        clearTimeout(timer);
        timer = setTimeout(function () {
          btn.classList.remove("is-copied");
          if (labelEl) labelEl.textContent = "复制";
        }, 1800);
      }
    });
  }

  function initNav() {
    const nav = document.getElementById("site-nav");
    const toggle = document.getElementById("nav-toggle");
    if (!nav || !toggle) return;
    const panel = document.getElementById("nav-panel");

    function close() {
      nav.classList.remove("is-open");
      toggle.setAttribute("aria-expanded", "false");
      toggle.setAttribute("aria-label", "打开导航");
    }
    toggle.addEventListener("click", function () {
      const open = nav.classList.toggle("is-open");
      toggle.setAttribute("aria-expanded", open ? "true" : "false");
      toggle.setAttribute("aria-label", open ? "关闭导航" : "打开导航");
    });
    if (panel) {
      panel.addEventListener("click", function (ev) {
        if (!ev.target || !ev.target.closest) return;
        if (ev.target.closest("a") || ev.target.closest("[data-feedback-open]")) close();
      });
    }
    document.addEventListener("click", function (ev) {
      if (!nav.classList.contains("is-open")) return;
      if (ev.target && ev.target.closest && ev.target.closest("#site-nav")) return;
      close();
    });
    document.addEventListener("keydown", function (ev) {
      if (ev.key === "Escape") close();
    });
    if (window.matchMedia) {
      const wide = window.matchMedia("(min-width: 900px)");
      if (wide.addEventListener) {
        wide.addEventListener("change", function (ev) { if (ev.matches) close(); });
      }
    }

    let ticking = false;
    function onScroll() {
      if (ticking) return;
      ticking = true;
      window.requestAnimationFrame(function () {
        nav.classList.toggle("is-scrolled", window.scrollY > 8);
        ticking = false;
      });
    }
    window.addEventListener("scroll", onScroll, { passive: true });
    onScroll();
  }

  function initReveal() {
    if (reduceMotion) return;
    const els = Array.prototype.slice.call(document.querySelectorAll(".reveal"));
    if (!els.length) return;

    if (!("IntersectionObserver" in window)) {
      els.forEach(function (el) { el.classList.add("is-visible"); });
      return;
    }
    document.body.classList.add("js-ready");

    const io = new IntersectionObserver(function (entries) {
      entries.forEach(function (entry) {
        if (!entry.isIntersecting) return;
        entry.target.classList.add("is-visible");
        io.unobserve(entry.target);
      });
    }, { rootMargin: "0px 0px -7% 0px", threshold: 0.06 });

    els.forEach(function (el) { io.observe(el); });

    // Safety: anything already inside the first viewport gets a soft reveal even
    // if the observer callback is delayed by a busy main thread.
    window.setTimeout(function () {
      const vh = window.innerHeight || document.documentElement.clientHeight || 0;
      els.forEach(function (el) {
        if (el.classList.contains("is-visible")) return;
        const r = el.getBoundingClientRect();
        if (r.top < vh * 1.02 && r.bottom > 0) el.classList.add("is-visible");
      });
    }, 1200);
  }

  function initPhoneParallax() {
    if (reduceMotion) return;
    const fine = window.matchMedia && window.matchMedia("(hover: hover) and (pointer: fine)").matches;
    if (!fine) return;
    const visual = document.querySelector(".hero-visual");
    const phone = visual && visual.querySelector(".phone");
    if (!visual || !phone) return;
    visual.addEventListener("pointermove", function (ev) {
      const r = visual.getBoundingClientRect();
      if (!r.width || !r.height) return;
      const px = (ev.clientX - r.left) / r.width - 0.5;
      const py = (ev.clientY - r.top) / r.height - 0.5;
      phone.style.setProperty("--ry", (-8 + px * 8).toFixed(2) + "deg");
      phone.style.setProperty("--rx", (4 - py * 6).toFixed(2) + "deg");
    });
    visual.addEventListener("pointerleave", function () {
      phone.style.removeProperty("--ry");
      phone.style.removeProperty("--rx");
    });
  }

  function initFeedback() {
    const dlg = document.getElementById("feedback-dialog");
    const form = document.getElementById("feedback-form");
    if (!dlg || !form) return;

    const status = document.getElementById("feedback-status");
    const channel = document.getElementById("feedback-channel");
    const submit = document.getElementById("feedback-submit");
    const kindEl = document.getElementById("feedback-kind");
    const messageEl = document.getElementById("feedback-message");
    const contactEl = document.getElementById("feedback-contact");

    const hasEndpoint = !!(cfg.feedbackEndpoint && cfg.feedbackEndpoint.trim());
    const hasEmail = !!(cfg.feedbackEmail && cfg.feedbackEmail.trim());

    if (submit) {
      submit.textContent = hasEndpoint ? "提交反馈" : (hasEmail ? "用邮件发送" : "复制反馈内容");
    }
    if (channel) {
      channel.textContent = hasEndpoint
        ? "反馈将发送到页面配置的反馈服务。"
        : (hasEmail
          ? "将打开邮件客户端，发送到页面配置的反馈邮箱。"
          : "反馈通道尚未接入（占位）。提交不会假装已发送，只会把内容复制到剪贴板。");
    }

    function setStatus(text, warn) {
      if (!status) return;
      status.textContent = text || "";
      status.classList.toggle("is-warn", !!warn);
    }

    function openDialog() {
      if (typeof dlg.showModal === "function") {
        if (!dlg.open) dlg.showModal();
      } else {
        dlg.setAttribute("open", "");
      }
    }
    function closeDialog() {
      if (typeof dlg.close === "function" && dlg.open) dlg.close();
      else dlg.removeAttribute("open");
    }

    document.querySelectorAll("[data-feedback-open]").forEach(function (btn) {
      btn.addEventListener("click", function () {
        openDialog();
        window.setTimeout(function () { if (messageEl) messageEl.focus(); }, 60);
      });
    });
    document.querySelectorAll("[data-feedback-close]").forEach(function (btn) {
      btn.addEventListener("click", closeDialog);
    });
    dlg.addEventListener("click", function (ev) {
      if (ev.target === dlg) closeDialog();
    });

    form.addEventListener("submit", async function (ev) {
      ev.preventDefault();
      const kind = kindEl ? kindEl.value : "其他";
      const message = messageEl ? messageEl.value.trim() : "";
      const contact = contactEl ? contactEl.value.trim() : "";
      if (!message) {
        setStatus("请先写点内容，再提交。", true);
        if (messageEl) messageEl.focus();
        return;
      }

      const text = [
        "【提权 tools 反馈】",
        "类型：" + kind,
        "版本：" + cfg.version,
        "内容：" + message,
        "联系方式：" + (contact || "未填"),
        "页面：" + window.location.href
      ].join("\n");

      if (hasEndpoint) {
        if (submit) { submit.disabled = true; submit.textContent = "提交中…"; }
        setStatus("");
        try {
          const res = await fetch(cfg.feedbackEndpoint, {
            method: "POST",
            headers: { "Content-Type": "application/json", "Accept": "application/json" },
            body: JSON.stringify({
              type: "feedback",
              app: cfg.appName,
              version: cfg.version,
              kind: kind,
              message: message,
              contact: contact,
              page: window.location.href,
              at: new Date().toISOString()
            })
          });
          if (!res.ok) throw new Error("HTTP " + res.status);
          setStatus("已提交，感谢反馈。");
          form.reset();
        } catch (err) {
          setStatus("提交失败：通道不可用。内容未发送，可再试或复制后通过其他渠道反馈。", true);
        } finally {
          if (submit) { submit.disabled = false; submit.textContent = "提交反馈"; }
        }
        return;
      }

      if (hasEmail) {
        const subject = encodeURIComponent("提权 tools 反馈：" + kind + "（" + cfg.version + "）");
        const body = encodeURIComponent(text);
        window.location.href = "mailto:" + cfg.feedbackEmail.trim() + "?subject=" + subject + "&body=" + body;
        setStatus("已尝试打开邮件客户端；发送前请确认收件人与内容。");
        return;
      }

      const ok = await copyText(text);
      setStatus(ok
        ? "反馈通道尚未接入，内容已复制到剪贴板；可粘贴到应用内反馈或正式仓库公布后的 Issues。"
        : "反馈通道尚未接入，且复制失败；请手动选择内容复制。", !ok);
    });
  }

  hydrateConfig();
  initCopySha();
  initNav();
  initReveal();
  initPhoneParallax();
  initFeedback();
})();
