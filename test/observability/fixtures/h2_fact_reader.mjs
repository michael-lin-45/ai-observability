export function parseH2List(output) {
  return output.trim().split(/\r?\n\s*\r?\n/).map((record) => Object.fromEntries(
    record.split(/\r?\n/).filter((line) => /^[a-z_]+\s*:/.test(line))
      .map((line) => { const index = line.indexOf(':'); return [line.slice(0, index).trim(), line.slice(index + 1).trim()]; }),
  )).filter((record) => record.event_id);
}
