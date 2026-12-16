# Assistant Command Protocol — v1

This is the first executable foundation for the Cartoon Studio assistant bridge.

## Current scope

- A versioned, typed in-memory change-set model.
- Commands currently defined: create scene, show/hide layer, set camera keyframe.
- Pure validation against a project snapshot: project ID, revision, ownership of scene/layer IDs, numeric bounds, command count and duplicate camera keys.
- Validation is read-only. It does not write to SQLite and cannot change a project.

## Safety contract

The eventual bridge must follow this order:

1. Read a project snapshot and its revision.
2. Prepare a change set against that exact revision.
3. Validate every command and show a human-readable preview.
4. Ask the user to approve the complete change set.
5. Apply all approved commands in one database transaction.
6. Record an undo checkpoint and the resulting revision.

A stale revision must be rejected rather than overwriting newer user edits. Commands must never target IDs outside the selected project.

## Not connected yet

This commit does not create a network connection from ChatGPT to the Android device. It is the typed validation layer required before adding a transport. A later step must implement serialization, preview/apply/undo, and then a separately secured transport. No project data is uploaded by this code.
