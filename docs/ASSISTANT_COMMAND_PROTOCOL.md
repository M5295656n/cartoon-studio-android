# Assistant Command Protocol — v1

The first Cartoon Studio assistant workflow uses a manual, offline JSON handoff between the Android app and ChatGPT.

## Current workflow

1. From a project's action menu, choose **Передать контекст ChatGPT**.
2. The app writes a bounded JSON context containing project metadata, scene summaries, layer summaries, frame rate and revision.
3. Artwork, asset bytes, local filesystem paths, strokes and other private project contents are excluded.
4. Attach that JSON file to a ChatGPT conversation. The assistant can prepare a separate command JSON file for the same project and revision.
5. In the same project's action menu, choose **Импорт команд ChatGPT** and select the command file.
6. The app strictly parses the file, checks its protocol/schema, project identity and current revision, then displays a human-readable preview.
7. The user must explicitly approve the complete change set before anything is written.

## Supported commands

- **create_scene**: creates a scene and its initial frame at a requested position.
- **set_layer_visibility**: changes visibility of a layer belonging to the selected project.
- **ensure_scene_frame_count**: extends a scene with blank frames up to the requested length; it never shortens an existing scene.
- **set_camera_keyframe**: creates or replaces a camera keyframe for a scene in the selected project.
- **set_image_glow_mask**: writes assistant-generated vector mask strokes onto a selected static image. Coordinates are normalized to the image bounds, so the assistant can prepare the mask after inspecting the actual image.
- **animate_image_glow**: converts a masked static image into an animated object and creates a smooth glow-intensity ramp between two frames.

## Safety guarantees

- JSON command files are limited to 256 KiB; the parser rejects unknown fields, duplicate keys, malformed values, unsupported versions and trailing data.
- The app verifies that the command package belongs to the project selected in the UI.
- Validation checks project revision, scene/layer ownership, command count, frame range and camera numeric bounds.
- The complete change set is revalidated inside the SQLite write transaction immediately before applying it.
- All commands apply atomically. Any database failure rolls back the complete batch.
- The app returns a one-step, in-memory undo receipt. Undo is allowed only if the project has not changed since that batch was applied.
- Project revision timestamps are advanced by repository mutations so stale assistant packages are rejected.
- No network service, cloud storage, automatic broker/device access or background upload is used.

## Current limitations

- This is a manual file exchange, not a live ChatGPT-to-device connection.
- Undo is available immediately after applying the batch and is held in memory; it is not a persistent undo history.
- The supported command set is intentionally small. Timeline drawing, image placement, rig editing and video export are not assistant commands yet. Glow animation requires a glow mask already created inside the app; the command never accepts or exports a local file path.
- Camera and scene behavior still needs end-to-end testing in the Android app before the integration can be considered production-ready.
