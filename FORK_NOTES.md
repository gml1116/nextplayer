# Next Player Plus: provenance and modifications

This is an independently maintained community fork, based on the work of the Next Player authors and contributors. The original application, architecture, playback engine integration and pre-existing features belong to their respective authors. `gml1116` maintains the changes described below. This fork does not imply endorsement by the upstream authors.

这是基于他人开源代码完善的社区修改版。原项目及原有功能的署名和许可证保持不变；本仓库仅对下列增量修改负责。

## Source citation

| Source | Exact reference | Use in this fork |
| --- | --- | --- |
| Next Player, by the Next Player contributors | [anilbeesetti/nextplayer at f0a8d72](https://github.com/anilbeesetti/nextplayer/tree/f0a8d72c7c8fe5b4129186d7e0302ac4187c5496) | Original codebase; the source declares version 0.21.0. This identifies a commit, not a verified release tag. |
| Local feature work | [50a5cac](https://github.com/gml1116/nextplayer/commit/50a5cacd1447271dc5719fb26314d4130c0d0db6), [f3f61f4](https://github.com/gml1116/nextplayer/commit/f3f61f4f2cfe4499fe2ca62ce2a4732750693e79) | Recursive SMB playback, video previews and Plus branding. |

Machine-readable citation metadata is in [CITATION.cff](CITATION.cff). The original [LICENSE](LICENSE), source notices, credits and Git history are retained. The project remains distributed under its existing GNU GPL v3.0 license; no ownership of the upstream work is claimed.

## Modification record — 2026-12-03

- Scan an SMB directory recursively and build a deduplicated, ordered or shuffled playback queue using existing authentication and playback services.
- Show cancellable scan progress, report unreadable directories, preserve Chinese and reserved characters in paths, and reject oversized queues explicitly.
- Show network video artwork or frame previews with bounded background work and existing thumbnail preferences.
- Use the independent Next Player Plus application identity and add English, Simplified Chinese and Traditional Chinese resources.

The changes are available on `codex/nextplayer-plus-smb`. Existing upstream history has not been squashed or relabeled as original work by this fork.

## Verification and limits

The preceding implementation run recorded 491 automated tests passing, Android debug builds succeeding and repository formatting checks passing. Publication adds attribution documents and does not change playback code. No Android device, functioning emulator or real SMB server was available for end-to-end playback validation. Automated results are not a claim of device validation.

Do not commit local SDK paths, personal credentials, signing keys, APKs or build caches. Follow the upstream build documentation for source builds. Application releases, if distributed, must retain these notices and provide the corresponding source.
