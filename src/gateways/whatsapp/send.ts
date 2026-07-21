import type { WASocket, proto } from "@whiskeysockets/baileys";
import { markdownToWhatsApp, toWhatsappJid } from "./targets-runtime.js";
import { prepareOutboundMedia } from "./outbound-media-contract.js";
import type { SendTextOptions, SendMediaOptions } from "./types.js";

export async function sendTextMessage(
  socket: WASocket,
  to: string,
  text: string,
  options?: SendTextOptions,
): Promise<proto.WebMessageInfo> {
  const targetJid = toWhatsappJid(to);
  const formattedText = markdownToWhatsApp(text);

  const payload: any = {
    text: formattedText,
  };

  if (options?.quoted) {
    payload.quoted = options.quoted;
  }

  return await socket.sendMessage(targetJid, payload);
}

export async function sendMediaMessage(
  socket: WASocket,
  to: string,
  media: { buffer: Buffer; mimetype?: string; filename?: string },
  options?: SendMediaOptions,
): Promise<proto.WebMessageInfo> {
  const targetJid = toWhatsappJid(to);
  const prepared = await prepareOutboundMedia(media);

  let payload: any;
  const caption = options?.caption ? markdownToWhatsApp(options.caption) : undefined;

  switch (prepared.kind) {
    case "image":
      payload = {
        image: prepared.buffer,
        caption,
        mimetype: prepared.mimetype,
      };
      break;
    case "audio":
      payload = {
        audio: prepared.buffer,
        mimetype: prepared.mimetype,
        ptt: options?.ptt ?? true,
      };
      break;
    case "video":
      payload = {
        video: prepared.buffer,
        caption,
        mimetype: prepared.mimetype,
      };
      break;
    default:
      payload = {
        document: prepared.buffer,
        fileName: options?.fileName || prepared.filename || "file",
        caption,
        mimetype: prepared.mimetype,
      };
      break;
  }

  if (options?.quoted) {
    payload.quoted = options.quoted;
  }

  return await socket.sendMessage(targetJid, payload);
}
