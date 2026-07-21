const WHATSAPP_FENCE_PLACEHOLDER = "\x00FENCE";
const WHATSAPP_INLINE_CODE_PLACEHOLDER = "\x00CODE";
const WHATSAPP_PLACEHOLDER_TERMINATOR = "\x00";

function escapeRegExp(string: string): string {
  return string.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

export function normalizeE164(number: string): string {
  let cleaned = number.replace(/[^\d+]/g, "");
  if (!cleaned.startsWith("+")) {
    cleaned = "+" + cleaned;
  }
  return cleaned;
}

export function toWhatsappJid(number: string): string {
  const withoutPrefix = number.replace(/^whatsapp:/i, "").trim();
  if (withoutPrefix.includes("@")) {
    return withoutPrefix;
  }
  const e164 = normalizeE164(withoutPrefix);
  const digits = e164.replace(/\D/g, "");
  return `${digits}@s.whatsapp.net`;
}

export function jidToE164(jid: string): string | null {
  const match = jid.match(/^(\d+)(?::\d+)?@(s\.whatsapp\.net|hosted)$/);
  const phoneDigits = match?.[1];
  if (phoneDigits) {
    return `+${phoneDigits}`;
  }
  return null;
}

/**
 * Ported markdownToWhatsApp text formatter.
 * Converts LLM standard Markdown format into WhatsApp formatting:
 * - **bold** to *bold*
 * - ~~strike~~ to ~strike~
 * - Removes link markdown [text](url) => text (url)
 * - Preserves code blocks (```) and inline code (`code`) untouched.
 */
export function markdownToWhatsApp(text: string): string {
  if (!text) {
    return text;
  }

  const fences: string[] = [];
  let result = text.replace(/```[\s\S]*?```/g, (match) => {
    fences.push(match);
    return `${WHATSAPP_FENCE_PLACEHOLDER}${fences.length - 1}${WHATSAPP_PLACEHOLDER_TERMINATOR}`;
  });

  const inlineCodes: string[] = [];
  result = result.replace(/`[^`\n]+`/g, (match) => {
    inlineCodes.push(match);
    return `${WHATSAPP_INLINE_CODE_PLACEHOLDER}${inlineCodes.length - 1}${WHATSAPP_PLACEHOLDER_TERMINATOR}`;
  });

  // Convert markdown links [text](url) -> text (url)
  result = result.replace(/\[([^\]]+)\]\(([^)]+)\)/g, "$1 ($2)");

  // Convert combined GFM strong+emphasis before plain strong
  result = result.replace(/\*\*\*(.+?)\*\*\*/g, "*_$1_*");
  result = result.replace(/___(.+?)___/g, "*_$1_*");
  result = result.replace(/\*\*_(.+?)_\*\*/g, "*_$1_*");
  result = result.replace(/__\*(.+?)\*__/g, "*_$1_*");
  result = result.replace(/_\*\*(.+?)\*\*_/g, "*_$1_*");
  result = result.replace(/\*__(.+?)__\*/g, "*_$1_*");

  // Bold and Strikethrough
  result = result.replace(/\*\*(.+?)\*\*/g, "*$1*");
  result = result.replace(/__(.+?)__/g, "*$1*");
  result = result.replace(/~~(.+?)~~/g, "~$1~");

  // Restore placeholders
  const terminator = escapeRegExp(WHATSAPP_PLACEHOLDER_TERMINATOR);
  result = result.replace(
    new RegExp(`${escapeRegExp(WHATSAPP_INLINE_CODE_PLACEHOLDER)}(\\d+)${terminator}`, "g"),
    (_, idx) => inlineCodes[Number(idx)] ?? "",
  );
  result = result.replace(
    new RegExp(`${escapeRegExp(WHATSAPP_FENCE_PLACEHOLDER)}(\\d+)${terminator}`, "g"),
    (_, idx) => fences[Number(idx)] ?? "",
  );
  return result;
}
