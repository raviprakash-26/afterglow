import test from 'node:test';
import assert from 'node:assert/strict';
import {
  emptyWrappedStats, recordLocalPlay, addLocalListeningTime,
  recordYouTubePlay, addYouTubeWatchTime, summarizeWrapped, availableWrappedYears,
} from '../src/core/wrapped.js';

const date = (month, day = 15) => new Date(2026, month - 1, day, 12).getTime();

test('records local song plays and listening time by month', () => {
  const stats = emptyWrappedStats();
  const song = { source: 'local', id: 'track-1', title: 'Blue Hour', artist: 'Artist A', composer: 'Director A' };

  recordLocalPlay(stats, song, date(1));
  recordLocalPlay(stats, song, date(1, 20));
  addLocalListeningTime(stats, song, 185, date(1, 20));
  addLocalListeningTime(stats, song, 60, date(2));

  const summary = summarizeWrapped(stats, 2026);
  assert.equal(summary.localPlays, 2);
  assert.equal(summary.listeningSeconds, 245);
  assert.equal(summary.uniqueSongs, 1);
  assert.equal(summary.topSongs[0].name, 'Blue Hour');
  assert.equal(summary.topSongs[0].plays, 2);
  assert.equal(summary.topArtist.name, 'Artist A');
  assert.equal(summary.topDirector.name, 'Director A');
  assert.equal(summary.months[0].listeningSeconds, 185);
  assert.equal(summary.months[1].listeningSeconds, 60);
});

test('keeps YouTube playback totals separate from local music metadata', () => {
  const stats = emptyWrappedStats();
  recordYouTubePlay(stats, date(3));
  recordYouTubePlay(stats, date(3, 16));
  addYouTubeWatchTime(stats, 420, date(3, 16));

  const summary = summarizeWrapped(stats, 2026);
  assert.equal(summary.youtubePlays, 2);
  assert.equal(summary.youtubeSeconds, 420);
  assert.equal(summary.topSongs.length, 0);
  assert.equal(summary.topArtist, null);
  assert.equal(summary.topDirector, null);
  assert.equal(summary.months[2].youtubePlays, 2);
});

test('lists only years with data plus the current year', () => {
  const stats = emptyWrappedStats();
  recordLocalPlay(stats, { source: 'local', id: 'one', title: 'One' }, date(1));
  recordYouTubePlay(stats, new Date(2025, 5, 10).getTime());
  assert.deepEqual(availableWrappedYears(stats, 2026), [2026, 2025]);
});

test('keeps artist labels attached to the correct song when titles match', () => {
  const stats = emptyWrappedStats();
  recordLocalPlay(stats, { source: 'local', id: 'one', title: 'Theme', artist: 'Artist One' }, date(4));
  recordLocalPlay(stats, { source: 'local', id: 'two', title: 'Theme', artist: 'Artist Two' }, date(4));
  const summary = summarizeWrapped(stats, 2026);
  assert.deepEqual(summary.topSongs.map((song) => song.artist), ['Artist One', 'Artist Two']);
});
