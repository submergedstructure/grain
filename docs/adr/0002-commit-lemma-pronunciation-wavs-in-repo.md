# Commit uncompressed `.wav` Pronunciation Clips in the repository

We copy and commit the 1,000 spoken Polish `.wav` **Pronunciation Clips** (~42 MB total, 16-bit mono 24 kHz PCM) directly into the repository and serve them as-is on a dedicated application route. Keeping the clips versioned with the application provides zero-config local development and self-contained deployments without external storage setup or transcoding pipelines.

## Considered Options

- **External operator-configured directory outside Git**: Rejected for now because it requires out-of-band asset provisioning on every developer machine and deployment environment.
- **Transcode clips to compressed formats (MP3/M4A/Opus)**: Rejected because the short ~0.5–1.3 s mono 24 kHz WAV clips (~30–60 KB each) already play natively across desktop and mobile browsers when served with proper media headers, avoiding an extra encoding pipeline.

## Consequences

- Repository size grows with each committed batch of **Pronunciation Clips** (expanding to 5,000 **Lemmas** will add substantial binary volume to Git history unless a later decision migrates media to external storage).
- Future **Surface Form** or usage-pattern audio (issue `#9`) should re-evaluate repository storage before committing much larger audio volumes.
