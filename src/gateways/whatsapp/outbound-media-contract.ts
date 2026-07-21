import { execFile } from "node:child_process";
import fs from "node:fs/promises";
import path from "node:path";
import os from "node:os";
import { promisify } from "node:util";

const execFileAsync = promisify(execFile);

export interface LoadedMedia {
  buffer: Buffer;
  mimetype: string;
  filename?: string;
  kind: "image" | "audio" | "video" | "document";
}

export function inferMediaKind(mimetype: string): "image" | "audio" | "video" | "document" {
  const lower = mimetype.toLowerCase();
  if (lower.startsWith("image/")) return "image";
  if (lower.startsWith("audio/")) return "audio";
  if (lower.startsWith("video/")) return "video";
  return "document";
}

export function isNativeWhatsAppVoiceAudio(mimetype?: string, filename?: string): boolean {
  if (mimetype) {
    const norm = mimetype.toLowerCase();
    if (norm.includes("audio/ogg") || norm.includes("audio/opus")) {
      return true;
    }
  }
  if (filename) {
    const ext = path.extname(filename).toLowerCase();
    if (ext === ".ogg" || ext === ".opus") {
      return true;
    }
  }
  return false;
}

/**
 * Transcodes any non-native audio buffer to 48kHz Mono Opus in Ogg container using ffmpeg.
 */
export async function transcodeAudioToWhatsAppVoice(
  inputBuffer: Buffer,
  originalFilename?: string,
): Promise<Buffer> {
  const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), "wa-voice-"));
  const inputExt = originalFilename ? path.extname(originalFilename) || ".mp3" : ".mp3";
  const inputPath = path.join(tmpDir, `input${inputExt}`);
  const outputPath = path.join(tmpDir, "output.ogg");

  try {
    await fs.writeFile(inputPath, inputBuffer);
    await execFileAsync("ffmpeg", [
      "-y",
      "-i", inputPath,
      "-ac", "1",
      "-ar", "48000",
      "-c:a", "libopus",
      "-b:a", "64k",
      outputPath,
    ]);

    const convertedBuffer = await fs.readFile(outputPath);
    return convertedBuffer;
  } catch (err) {
    console.warn("[WhatsApp Media] FFmpeg audio transcode failed (is ffmpeg installed?). Falling back to raw buffer:", err);
    return inputBuffer;
  } finally {
    await fs.rm(tmpDir, { recursive: true, force: true }).catch(() => {});
  }
}

export async function prepareOutboundMedia(
  media: { buffer: Buffer; mimetype?: string; filename?: string },
): Promise<LoadedMedia> {
  const rawMime = media.mimetype || "application/octet-stream";
  const kind = inferMediaKind(rawMime);

  if (kind !== "audio") {
    return {
      buffer: media.buffer,
      mimetype: rawMime,
      filename: media.filename,
      kind,
    };
  }

  if (isNativeWhatsAppVoiceAudio(media.mimetype, media.filename)) {
    return {
      buffer: media.buffer,
      mimetype: "audio/ogg; codecs=opus",
      filename: media.filename || "voice.ogg",
      kind: "audio",
    };
  }

  // Transcode to Ogg Opus 48kHz mono
  const transcodedBuffer = await transcodeAudioToWhatsAppVoice(media.buffer, media.filename);
  return {
    buffer: transcodedBuffer,
    mimetype: "audio/ogg; codecs=opus",
    filename: "voice.ogg",
    kind: "audio",
  };
}
