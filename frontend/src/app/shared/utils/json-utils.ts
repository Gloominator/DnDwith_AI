export function stripMarkdownJson(raw?: string | null): string {
  if (!raw) {
    return '';
  }
  const match = raw.match(/```(?:json)?\s*([\s\S]*?)\s*```/i);
  return match ? match[1] : raw;
}

export function extractFirstJsonObject(raw?: string | null): string | null {
  if (!raw) {
    return null;
  }
  const text = raw.trim();
  const startIndex = text.indexOf('{');
  if (startIndex < 0) {
    return null;
  }

  let inString = false;
  let isEscaped = false;
  let depth = 0;

  for (let i = startIndex; i < text.length; i++) {
    const ch = text[i];

    if (inString) {
      if (isEscaped) {
        isEscaped = false;
      } else if (ch === '\\') {
        isEscaped = true;
      } else if (ch === '"') {
        inString = false;
      }
      continue;
    }

    if (ch === '"') {
      inString = true;
      continue;
    }

    if (ch === '{') {
      depth++;
    } else if (ch === '}') {
      depth--;
      if (depth === 0) {
        return text.substring(startIndex, i + 1);
      }
    }
  }

  return null;
}

export function parseJsonPayload(raw?: string | null): any {
  const unwrapped = stripMarkdownJson(raw);
  const candidate = extractFirstJsonObject(unwrapped) ?? unwrapped;
  return JSON.parse(candidate);
}

