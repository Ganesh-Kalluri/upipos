import type { WASocket, proto } from "@whiskeysockets/baileys";
import { toWhatsappJid } from "../targets-runtime.js";

export async function sendReaction(
  socket: WASocket,
  to: string,
  key: proto.IMessageKey,
  emoji: string,
): Promise<any> {
  const targetJid = toWhatsappJid(to);
  return await socket.sendMessage(targetJid, {
    react: {
      text: emoji,
      key,
    },
  });
}
