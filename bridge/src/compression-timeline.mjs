// Each point comes from a completed chunk/window in the original transfer task.
export function compressionTimeline(task) {
  return (task?.chunks || []).filter(c => Number(c.originalBytes) > 0).map(c => ({
    elapsedMillis: Math.max(0, Number(c.elapsedMillis) || 0),
    ratio: Number(c.compressedBytes) * 100 / Number(c.originalBytes),
    algorithm: c.algorithm,
    level: c.level,
    totalMillis: Number(c.compressionMillis || 0) + Number(c.modeledTransferMillis || 0) + Number(c.decompressionMillis || 0)
  })).sort((a, b) => a.elapsedMillis - b.elapsedMillis)
}
