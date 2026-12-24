'use strict';
// docs.js — what can be read from AngelOS and the little that can be set. Pure data: the server
// serves it, and the prober and the smoke require() it without a database.
const { resourceKey } = require('@jkos/suite-manifest');
const { SECTIONS } = require('./src/sources');

const STORIES_KEY = resourceKey('angelos', 'stories'), REPORT_KEY = resourceKey('angelos', 'report'), SETTINGS_KEY = resourceKey('angelos', 'settings');
const SCOPES = ['angelos:write'];
const VIEWS = ['top', 'latest', 'following', 'missed', ...SECTIONS];
/** Where a report stands. 'idle' means nothing is being done about it now. */
const STATES = ['idle', 'gathering', 'waiting', 'writing'];

const STORY = [
  { name: 'id', type: 'string' },
  { name: 'title', type: 'string', label: 'Headline, from the most reputable outlet that has it' },
  { name: 'summary', type: 'text', label: 'The report\'s summary once there is one, else an outlet\'s own line' },
  { name: 'url', type: 'string', label: 'That outlet\'s article' },
  { name: 'source', type: 'string', label: 'That outlet' },
  { name: 'at', type: 'string', label: 'Newest article' },
  { name: 'first_at', type: 'string', label: 'First article' },
  { name: 'section', type: 'enum', enum: SECTIONS },
  { name: 'sources', type: 'number', label: 'Outlets covering it' },
  { name: 'left', type: 'number', label: 'Of them, leaning left (an estimate)' },
  { name: 'center', type: 'number', label: 'Of them, in the centre (an estimate)' },
  { name: 'right', type: 'number', label: 'Of them, leaning right (an estimate)' },
  { name: 'missed', type: 'enum', enum: ['left', 'right'], label: 'The side that is barely covering it' },
  { name: 'picture', type: 'string', label: 'The outlet whose picture it has; the picture is at /picture/:id' },
  { name: 'report', type: 'boolean', label: 'A written report is ready' },
];

const CAPABILITIES = {
  app: 'angelos', version: 1,
  capabilities: [
    {
      id: 'writeReports', label: 'Get the news reports ready', method: 'POST', path: '/reports', scopes: SCOPES,
      body: [{ name: 'story', type: 'string', label: 'One story id; leave it out for the day\'s top stories' },
        { name: 'ai', type: 'boolean', label: 'False: quote the outlets, whatever the settings say' }],
      returns: [{ name: 'asked', type: 'number', label: 'Stories looked at' }], invalidates: [REPORT_KEY, STORIES_KEY],
      doc: 'Starts a report where one is due and returns at once; read it from the report dataset. With AI on, this uses the AI computer.',
    },
    {
      id: 'setNews', label: 'Change what the news follows', method: 'PATCH', path: '/settings', scopes: SCOPES,
      body: [
        { name: 'topics', type: 'json', of: 'string', label: 'Topics to follow, at most 30' },
        { name: 'ai', type: 'boolean', label: 'Have reports written by the AI' },
      ],
      returns: [{ name: 'topics', type: 'json', of: 'string' }, { name: 'ai', type: 'boolean' }, { name: 'ai_ready', type: 'boolean' }], invalidates: [SETTINGS_KEY, STORIES_KEY],
    },
  ],
};

const DATASETS = {
  app: 'angelos', version: 1,
  datasets: [
    {
      id: 'stories', label: 'News stories', path: '/stories', invalidates: [STORIES_KEY], item: STORY,
      filters: [
        { name: 'view', type: 'enum', enum: VIEWS, label: 'Which stories; top by default' },
        { name: 'q', type: 'string', label: 'Words the story must mention' },
      ],
    },
    {
      id: 'report', label: 'One story\'s report', path: '/report/:id', cardinality: 'one', invalidates: [REPORT_KEY],
      item: [
        ...STORY.filter((f) => f.name !== 'report'),
        { name: 'state', type: 'enum', enum: STATES, label: 'What is being done about the report now' },
        { name: 'how', type: 'enum', enum: ['written', 'quoted'], label: 'By the AI from the sources, or the outlets\' own sentences' },
        { name: 'written_at', type: 'string' },
        { name: 'points', type: 'json', item: [{ name: 'text', type: 'text' }, { name: 'refs', type: 'json', of: 'number' }] },
        { name: 'differ', type: 'text', label: 'Where the sources disagree' },
        { name: 'unclear', type: 'text', label: 'What is not known yet' },
        { name: 'quotes', type: 'json', item: [{ name: 'text', type: 'text' }, { name: 'who', type: 'string' }, { name: 'ref', type: 'number' }] },
        { name: 'cited', type: 'json', label: 'The numbered sources the report rests on', item: [{ name: 'n', type: 'number' }, { name: 'source', type: 'string' }, { name: 'title', type: 'string' }, { name: 'url', type: 'string' }] },
        { name: 'coverage', type: 'json', label: 'Every outlet that has it, most reputable first', item: [{ name: 'source', type: 'string' }, { name: 'side', type: 'string' }, { name: 'title', type: 'string' }, { name: 'url', type: 'string' }, { name: 'at', type: 'string' }] },
      ],
    },
    {
      id: 'settings', label: 'News settings', path: '/settings', cardinality: 'one', invalidates: [SETTINGS_KEY],
      item: [{ name: 'topics', type: 'json', of: 'string' }, { name: 'ai', type: 'boolean' }, { name: 'ai_ready', type: 'boolean', label: 'An AI is set up to write them' }],
    },
  ],
};

module.exports = { CAPABILITIES, DATASETS, VIEWS, SECTIONS };
