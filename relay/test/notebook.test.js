// Run with: node --test relay/test/
import { test } from "node:test";
import assert from "node:assert/strict";
import { PROPOSAL_TOOLS } from "../src/index.js";
import {
  READ_NOTEBOOK_TOOL,
  cleanNotebook,
  readNotebookEntry,
  NotebookInputError,
  MAX_FULL_NOTEBOOK_READS,
  MAX_NOTEBOOK_BODY,
} from "../src/notebook.js";

const BRIEF = {
  id: 3,
  title: "Master animation brief",
  date: "2026-03-01",
  body: "The tail is a question mark and the coat is cobalt blue. CUTOFF_DETAIL",
  open_question: "Which pose?",
  resolved: false,
};
const GROCERY = {
  id: 8,
  title: "Old grocery list",
  date: "2025-06-01",
  body: "milk, bread, and cobalt buttons",
  open_question: "",
  resolved: false,
};
const SUMMARY = {
  id: 11,
  title: "Chat summary: Tuesday",
  date: "2026-12-08",
  body: "We decided the tail is a question mark.",
  open_question: null,
  resolved: false,
};
const POSE = {
  id: 4,
  title: "Pose notes",
  date: "2026-02-01",
  body: "Sitting, tail curled.",
  open_question: "Standing or sitting?",
  resolved: true,
};

function entries() {
  return cleanNotebook([BRIEF, GROCERY, SUMMARY, POSE]);
}

test("the read tool is read-only and the edit tool requires a full read first", () => {
  assert.equal(READ_NOTEBOOK_TOOL.name, "read_notebook_entry");
  assert.equal(READ_NOTEBOOK_TOOL.input_schema.additionalProperties, false);
  assert.equal(READ_NOTEBOOK_TOOL.input_schema.properties.search.maxLength, 200);
  assert.match(READ_NOTEBOOK_TOOL.description, /changes nothing/);
  assert.match(READ_NOTEBOOK_TOOL.description, /not found/);
  const edit = PROPOSAL_TOOLS.find((tool) => tool.name === "propose_edit_notebook_entry");
  assert.match(edit.description, /read_notebook_entry/);
  assert.match(edit.description, /in full/);
  assert.match(edit.description, /\[…shortened\]/);
});

test("a notebook list is checked and kept off the system prompt path", () => {
  assert.deepEqual(cleanNotebook(undefined), []);
  const cleaned = cleanNotebook([BRIEF, { id: 4, title: "Pose notes", body: "Sitting.", open_question: null }]);
  assert.equal(cleaned[0].openQuestion, "Which pose?");
  assert.equal(cleaned[1].openQuestion, "");
  assert.equal(cleaned[1].resolved, false);
  assert.equal(cleanNotebook([POSE])[0].resolved, true);

  assert.throws(() => cleanNotebook({ id: 1 }), NotebookInputError);
  assert.throws(() => cleanNotebook([BRIEF, { ...GROCERY, id: 3 }]), /two entries with id 3/);
  assert.throws(() => cleanNotebook([{ ...BRIEF, body: "x".repeat(MAX_NOTEBOOK_BODY + 1) }]), /body/);
  const tooMany = Array.from({ length: 501 }, (_, i) => ({ id: i + 1, title: "T", body: "" }));
  assert.throws(() => cleanNotebook(tooMany), (e) => e instanceof NotebookInputError && e.status === 413);
});

test("entry id returns the full entry, including a resolved question", () => {
  const hit = readNotebookEntry(entries(), { entry_id: 4 }, { fullReads: 0 });
  assert.equal(hit.full, true);
  assert.deepEqual(hit.body, {
    found: true,
    id: 4,
    title: "Pose notes",
    date: "2026-02-01",
    body: "Sitting, tail curled.",
    open_question: "Standing or sitting?",
    resolved: true,
  });
  // The model sometimes sends the id as text.
  assert.equal(readNotebookEntry(entries(), { entry_id: "3" }, { fullReads: 0 }).body.body.includes("CUTOFF_DETAIL"), true);
});

test("a title or a keyword finds one entry, including older and summary entries", () => {
  const byTitle = readNotebookEntry(entries(), { search: "master brief" }, { fullReads: 0 });
  assert.equal(byTitle.full, true);
  assert.equal(byTitle.body.id, 3);
  assert.match(byTitle.body.body, /CUTOFF_DETAIL/);

  const byKeyword = readNotebookEntry(entries(), { search: "cobalt buttons" }, { fullReads: 0 });
  assert.equal(byKeyword.body.id, 8);

  const summary = readNotebookEntry(entries(), { search: "chat summary" }, { fullReads: 0 });
  assert.equal(summary.full, true);
  assert.equal(summary.body.id, 11);
  assert.match(summary.body.body, /question mark/);
});

test("several matches are ids and titles only, and a miss says not found", () => {
  const many = readNotebookEntry(entries(), { search: "cobalt" }, { fullReads: 0 });
  assert.equal(many.full, false);
  assert.equal(many.body.error, "multiple_matches");
  assert.deepEqual(many.body.matches, [
    { id: 3, title: "Master animation brief" },
    { id: 8, title: "Old grocery list" },
  ]);
  assert.equal(JSON.stringify(many.body).includes("CUTOFF_DETAIL"), false);
  assert.equal(JSON.stringify(many.body).includes("cobalt buttons"), false);

  const missing = readNotebookEntry(entries(), { entry_id: 99 }, { fullReads: 0 });
  assert.equal(missing.full, false);
  assert.equal(missing.body.error, "not_found");
  assert.match(missing.body.message, /id 99/);
  assert.equal(JSON.stringify(missing.body).includes("CUTOFF_DETAIL"), false);

  const none = readNotebookEntry(entries(), { search: "purple unicorn" }, { fullReads: 0 });
  assert.equal(none.body.error, "not_found");
  assert.match(none.body.message, /purple unicorn/);
  assert.equal("body" in none.body, false);

  const unnamed = readNotebookEntry(entries(), {}, { fullReads: 0 });
  assert.equal(unnamed.body.error, "not_found");
});

test("only three full reads return a body; a search list does not use one up", () => {
  const listed = readNotebookEntry(entries(), { search: "cobalt" }, { fullReads: 2 });
  assert.equal(listed.full, false);
  assert.equal(listed.body.error, "multiple_matches");

  let used = 0;
  for (const id of [3, 8, 11]) {
    const hit = readNotebookEntry(entries(), { entry_id: id }, { fullReads: used });
    assert.equal(hit.full, true, `read ${id}`);
    used += 1;
  }
  assert.equal(used, MAX_FULL_NOTEBOOK_READS);
  const blocked = readNotebookEntry(entries(), { entry_id: 4 }, { fullReads: used });
  assert.equal(blocked.full, false);
  assert.equal(blocked.body.error, "read_limit");
  assert.equal("body" in blocked.body, false);
  assert.equal(JSON.stringify(blocked.body).includes("Sitting"), false);
});
