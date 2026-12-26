// Sonora Wrapped aggregates only playback activity generated inside this app.
// YouTube sessions are stored as anonymous monthly totals: no video or channel metadata.
export function emptyWrappedStats() {
  return { version: 1, startedAt: null, localRecords: [], youtubeMonths: [] };
}

function dateParts(timestamp) {
  const date = new Date(timestamp);
  return { year: date.getFullYear(), month: date.getMonth() + 1 };
}

function clean(value) {
  return String(value ?? '').trim();
}

function localRecord(stats, item, timestamp) {
  const { year, month } = dateParts(timestamp);
  const id = clean(item.id) || clean(item.title) || 'unknown';
  let record = stats.localRecords.find((entry) =>
    entry.year === year && entry.month === month && entry.id === id);
  if (!record) {
    record = { year, month, id, title: '', artist: '', composer: '', plays: 0, seconds: 0 };
    stats.localRecords.push(record);
  }
  record.title = clean(item.title) || record.title || 'Unknown title';
  record.artist = clean(item.artist) || record.artist;
  record.composer = clean(item.composer) || record.composer;
  stats.startedAt ??= timestamp;
  return record;
}

function youtubeMonth(stats, timestamp) {
  const { year, month } = dateParts(timestamp);
  let record = stats.youtubeMonths.find((entry) => entry.year === year && entry.month === month);
  if (!record) {
    record = { year, month, plays: 0, seconds: 0 };
    stats.youtubeMonths.push(record);
  }
  stats.startedAt ??= timestamp;
  return record;
}

export function recordLocalPlay(stats, item, timestamp = Date.now()) {
  if (!item || item.source !== 'local') return;
  localRecord(stats, item, timestamp).plays++;
}

export function addLocalListeningTime(stats, item, seconds, timestamp = Date.now()) {
  if (!item || item.source !== 'local' || !Number.isFinite(seconds) || seconds <= 0) return;
  localRecord(stats, item, timestamp).seconds += seconds;
}

export function recordYouTubePlay(stats, timestamp = Date.now()) {
  youtubeMonth(stats, timestamp).plays++;
}

export function addYouTubeWatchTime(stats, seconds, timestamp = Date.now()) {
  if (!Number.isFinite(seconds) || seconds <= 0) return;
  youtubeMonth(stats, timestamp).seconds += seconds;
}

function aggregate(records, keyFor, labelFor) {
  const grouped = new Map();
  for (const record of records) {
    const label = clean(labelFor(record));
    if (!label) continue;
    const key = keyFor(record, label);
    const current = grouped.get(key) ?? { id: key, name: label, plays: 0, seconds: 0 };
    current.plays += record.plays;
    current.seconds += record.seconds;
    grouped.set(key, current);
  }
  return [...grouped.values()].sort((a, b) =>
    b.seconds - a.seconds || b.plays - a.plays || a.name.localeCompare(b.name));
}

export function availableWrappedYears(stats, currentYear = new Date().getFullYear()) {
  const years = new Set([currentYear]);
  for (const record of stats.localRecords ?? []) years.add(record.year);
  for (const record of stats.youtubeMonths ?? []) years.add(record.year);
  return [...years].filter(Number.isFinite).sort((a, b) => b - a);
}

export function summarizeWrapped(stats, year) {
  const local = (stats.localRecords ?? []).filter((record) => record.year === year);
  const youtube = (stats.youtubeMonths ?? []).filter((record) => record.year === year);
  const topSongs = aggregate(local, (record) => record.id, (record) => record.title)
    .map((song) => ({
      ...song,
      artist: local.find((record) => record.id === song.id && record.artist)?.artist ?? '',
    }))
    .sort((a, b) => b.plays - a.plays || b.seconds - a.seconds)
    .slice(0, 5);
  const topArtists = aggregate(local, (_record, label) => label.toLocaleLowerCase(), (record) => record.artist);
  const topDirectors = aggregate(local, (_record, label) => label.toLocaleLowerCase(), (record) => record.composer);
  const months = Array.from({ length: 12 }, (_, index) => {
    const month = index + 1;
    return {
      month,
      listeningSeconds: local.filter((record) => record.month === month)
        .reduce((sum, record) => sum + record.seconds, 0),
      youtubeSeconds: youtube.filter((record) => record.month === month)
        .reduce((sum, record) => sum + record.seconds, 0),
      youtubePlays: youtube.filter((record) => record.month === month)
        .reduce((sum, record) => sum + record.plays, 0),
    };
  });
  return {
    year,
    listeningSeconds: local.reduce((sum, record) => sum + record.seconds, 0),
    youtubeSeconds: youtube.reduce((sum, record) => sum + record.seconds, 0),
    localPlays: local.reduce((sum, record) => sum + record.plays, 0),
    youtubePlays: youtube.reduce((sum, record) => sum + record.plays, 0),
    uniqueSongs: new Set(local.map((record) => record.id)).size,
    topSongs,
    topArtist: topArtists[0] ?? null,
    topDirector: topDirectors[0] ?? null,
    topArtists: topArtists.slice(0, 5),
    topDirectors: topDirectors.slice(0, 5),
    months,
  };
}
