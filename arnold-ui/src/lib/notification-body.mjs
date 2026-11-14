const CHANGE_REQUEST_KEY = /^[a-z]+:[^:\s]+:(\d+)$/i;

// Analysis bodies start with the raw "provider:repositoryId:iid" key; show it as "!iid" for people.
export function notificationBodyLines(body) {
  const lines = (body || '').split('\n').map((line) => line.trim()).filter(Boolean);
  const key = lines[0]?.match(CHANGE_REQUEST_KEY);
  if (key) lines[0] = `!${key[1]}`;
  return lines;
}
