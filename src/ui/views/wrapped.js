import { h } from '../dom.js';
import { availableWrappedYears, summarizeWrapped } from '../../core/wrapped.js';

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

function timeLabel(seconds) {
  const minutes = Math.floor((seconds || 0) / 60);
  if (minutes < 60) return `${minutes} min`;
  const hours = Math.floor(minutes / 60);
  const remainder = minutes % 60;
  return remainder ? `${hours} hr ${remainder} min` : `${hours} hr`;
}

function highlight(label, name, detail, extra = '') {
  return h('article', { class: 'wrapped-highlight' },
    h('p', { class: 'wrapped-label' }, label),
    h('h2', {}, name || 'Not enough data yet'),
    detail && h('p', { class: 'wrapped-detail' }, detail),
    extra && h('p', { class: 'wrapped-extra' }, extra));
}

function metric(label, value, detail) {
  return h('article', { class: 'wrapped-metric' },
    h('p', { class: 'wrapped-label' }, label),
    h('strong', {}, value),
    h('p', { class: 'wrapped-detail' }, detail));
}

export function wrappedView(app) {
  const currentYear = new Date().getFullYear();
  const years = availableWrappedYears(app.wrappedStats, currentYear);
  const year = Number(app.wrappedYear || currentYear);
  const summary = summarizeWrapped(app.wrappedStats, year);
  const songs = summary.topSongs;
  const topSong = songs[0];
  const monthMax = Math.max(1, ...summary.months.map((month) =>
    month.listeningSeconds + month.youtubeSeconds));

  return [
    h('header', { class: 'view-head wrapped-head' },
      h('div', {}, h('p', { class: 'wrapped-kicker' }, 'SONORA · YEAR IN REVIEW'),
        h('h1', {}, 'Your Wrapped'),
        h('p', { class: 'hint' }, 'The songs you played and the time you spent with Sonora.')),
      h('label', { class: 'wrapped-year' }, 'Year',
        h('select', { value: String(year), 'aria-label': 'Wrapped year', onchange: (event) => {
          app.wrappedYear = Number(event.target.value);
          app.render();
        } }, years.map((value) => h('option', { value: String(value), selected: value === year }, String(value)))))),

    summary.localPlays || summary.youtubePlays
      ? h('section', { class: 'wrapped-hero' },
        h('p', { class: 'wrapped-kicker' }, `YOUR ${year.toString()} SOUNDTRACK`),
        h('h2', {}, 'A year made of moments.'),
        h('p', {}, 'Every play adds another line to your personal listening story.'),
        h('div', { class: 'wrapped-metrics' },
          metric('Local listening', timeLabel(summary.listeningSeconds), `${summary.localPlays} song plays`),
          metric('YouTube playback', timeLabel(summary.youtubeSeconds), `${summary.youtubePlays} video sessions in Sonora`),
          metric('Songs played', String(summary.uniqueSongs), 'Unique local tracks')),
      )
      : h('section', { class: 'wrapped-empty' },
        h('h2', {}, 'Your story starts here.'),
        h('p', {}, `Sonora will build your ${year} Wrapped as you listen. Play local music or YouTube videos and your activity will appear here.`),
        h('p', { class: 'wrapped-detail' }, 'This history starts with this feature; earlier listening cannot be reconstructed.')),

    h('section', { class: 'wrapped-highlights' },
      h('header', {}, h('h2', {}, 'Your listening highlights')),
      highlight('MOST-PLAYED SONG', topSong?.name, topSong
        ? `${topSong.plays} plays · ${timeLabel(topSong.seconds)} listened`
        : 'Your local music plays will appear here.'),
      highlight('MOST-HEARD ARTIST', summary.topArtist?.name,
        summary.topArtist ? `${summary.topArtist.plays} plays · ${timeLabel(summary.topArtist.seconds)} listened` : 'Artist information comes from your local audio tags.'),
      highlight('MUSIC DIRECTOR', summary.topDirector?.name,
        summary.topDirector ? `${summary.topDirector.plays} plays · ${timeLabel(summary.topDirector.seconds)} listened` : 'Shown when your music files include a Composer tag.')),
    
    h('section', { class: 'wrapped-panel' },
      h('header', {}, h('h2', {}, 'Month by month'),
        h('p', { class: 'hint' }, 'Local listening and YouTube playback in Sonora')),
      h('div', { class: 'wrapped-legend' },
        h('span', {}, h('i', { class: 'wrapped-legend-local' }), 'Local music'),
        h('span', {}, h('i', { class: 'wrapped-legend-youtube' }), 'YouTube')),
      h('div', { class: 'wrapped-months' }, summary.months.map((month) => {
        const listening = Math.round(month.listeningSeconds / monthMax * 100);
        const youtube = Math.round(month.youtubeSeconds / monthMax * 100);
        return h('div', { class: 'wrapped-month' },
          h('span', {}, MONTHS[month.month - 1]),
          h('div', { class: 'wrapped-month-bars' },
            h('i', { class: 'wrapped-bar-local', style: `width:${listening}%` }),
            h('i', { class: 'wrapped-bar-youtube', style: `width:${youtube}%` })),
          h('small', {}, timeLabel(month.listeningSeconds + month.youtubeSeconds)));
      }))),

    h('section', { class: 'wrapped-panel' },
      h('header', {}, h('h2', {}, 'Your top songs'),
        h('p', { class: 'hint' }, 'Ranked by plays from your local music library')),
      songs.length
        ? h('ol', { class: 'wrapped-top-list' }, songs.map((song, index) =>
          h('li', {},
            h('span', { class: 'wrapped-rank' }, String(index + 1).padStart(2, '0')),
            h('span', { class: 'wrapped-song-copy' },
              h('strong', {}, song.name),
              h('small', {}, song.artist || 'Unknown artist')),
            h('span', { class: 'wrapped-song-count' }, `${song.plays} plays`))))
        : h('p', { class: 'hint' }, 'Your top songs will appear after you play local music.')),

    h('p', { class: 'wrapped-footnote' },
      app.wrappedStats.startedAt
        ? `Tracking started ${new Date(app.wrappedStats.startedAt).toLocaleDateString()} · Your history stays on this device.`
        : 'Your Wrapped history stays on this device and is not uploaded to Sonora.',
      ' YouTube figures reflect playback inside Sonora, not your complete YouTube watch history. YouTube channel rankings are not included.'),
  ];
}
