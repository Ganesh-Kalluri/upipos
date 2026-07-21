import type { WASocket, WAMessage } from "@whiskeysockets/baileys";
import type { ParsedInboundMessage } from "../types.js";
import { MessageDeduplicationCache } from "./dedupe.js";
import { downloadInboundMedia } from "./media.js";
import { jidToE164 } from "../targets-runtime.js";

export interface MonitorOptions {
  dedupeCache: MessageDeduplicationCache;
  onMessage: (message: ParsedInboundMessage) => void;
  onError?: (err: Error) => void;
}

export function registerInboundMonitor(socket: WASocket, options: MonitorOptions): () => void {
  const handler = async ({ messages, type }: { messages: WAMessage[]; type: string }) => {
    if (type !== "notify") return;

    for (const msg of messages) {
      try {
        if (!msg.message || !msg.key) continue;

        const messageId = msg.key.id || "";
        const fromMe = Boolean(msg.key.fromMe);

        // Filter duplicates and self-chat echoes
        if (options.dedupeCache.isDuplicateOrSelfEcho(messageId, fromMe)) {
          continue;
        }

        const remoteJid = msg.key.remoteJid || "";
        if (!remoteJid || remoteJid === "status@broadcast") continue;

        const senderName = msg.pushName || undefined;
        const e164 = jidToE164(remoteJid) || remoteJid;

        // Extract text
        const text =
          msg.message.conversation ||
          msg.message.extendedTextMessage?.text ||
          msg.message.imageMessage?.caption ||
          msg.message.videoMessage?.caption ||
          msg.message.documentMessage?.caption ||
          "";

        // Check if media is attached
        let media: { buffer: Buffer; mimetype: string; filename?: string } | undefined;
        const isMedia =
          msg.message.imageMessage ||
          msg.message.audioMessage ||
          msg.message.videoMessage ||
          msg.message.documentMessage ||
          msg.message.stickerMessage;

        if (isMedia) {
          const downloaded = await downloadInboundMedia(msg);
          if (downloaded) {
            media = downloaded;
          }
        }

        const parsed: ParsedInboundMessage = {
          id: messageId,
          from: e164,
          fromJid: remoteJid,
          fromMe,
          senderName,
          timestamp: typeof msg.messageTimestamp === "number" ? msg.messageTimestamp : Number(msg.messageTimestamp || 0),
          text: text || undefined,
          media,
          rawMessage: msg,
        };

        options.onMessage(parsed);
      } catch (err) {
        options.onError?.(err instanceof Error ? err : new Error(String(err)));
      }
    }
  };

  socket.ev.on("messages.upsert", handler);

  return () => {
    socket.ev.off("messages.upsert", handler);
  };
}
