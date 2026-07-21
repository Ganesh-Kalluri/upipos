import { downloadMediaMessage, type WAMessage } from "@whiskeysockets/baileys";
import pino from "pino";

export async function downloadInboundMedia(
  message: WAMessage,
): Promise<{ buffer: Buffer; mimetype: string; filename?: string } | null> {
  try {
    const msg = message.message;
    if (!msg) return null;

    const mediaMessage =
      msg.imageMessage ||
      msg.audioMessage ||
      msg.videoMessage ||
      msg.documentMessage ||
      msg.stickerMessage;

    if (!mediaMessage) return null;

    const mimetype = mediaMessage.mimetype || "application/octet-stream";
    const filename = (mediaMessage as any).fileName || (mediaMessage as any).title;

    const buffer = await downloadMediaMessage(
      message,
      "buffer",
      {},
      {
        logger: pino({ level: "silent" }) as any,
        reconnect: async () => {},
      },
    );

    return {
      buffer: Buffer.from(buffer),
      mimetype,
      filename,
    };
  } catch (err) {
    console.warn("[WhatsApp Inbound Media] Failed to download media attachment:", err);
    return null;
  }
}
