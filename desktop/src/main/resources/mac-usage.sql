-- Some local visits have no source relationship. A dangling reference, in
-- contrast, could be a synced device and must not be attributed to this Mac.
WITH clipped AS (
    SELECT o.ZVALUESTRING AS app, MAX(o.ZSTARTDATE, $from) AS lo, MIN(o.ZENDDATE, $until) AS hi
    FROM ZOBJECT AS o LEFT JOIN ZSOURCE AS s ON o.ZSOURCE = s.Z_PK
    WHERE o.ZSTREAMNAME = '/app/usage'
      AND (o.ZSOURCE IS NULL OR (s.Z_PK IS NOT NULL AND COALESCE(s.ZDEVICEID, '') = ''))
      AND typeof(o.ZSTARTDATE) IN ('integer', 'real') AND typeof(o.ZENDDATE) IN ('integer', 'real')
      AND o.ZENDDATE > $from AND o.ZSTARTDATE < $until AND o.ZENDDATE > o.ZSTARTDATE
      -- SQLite REAL includes infinities. Both Apple timestamps must describe calendar dates.
      AND date(o.ZSTARTDATE + 978307200, 'unixepoch') IS NOT NULL
      AND date(o.ZENDDATE + 978307200, 'unixepoch') IS NOT NULL
      AND typeof(o.ZVALUESTRING) = 'text' AND length(o.ZVALUESTRING) BETWEEN 1 AND 255
      AND instr(o.ZVALUESTRING, char(0)) = 0 AND o.ZVALUESTRING NOT GLOB '*[^a-zA-Z0-9._+-]*'
), covered AS (
    -- Count only the part beyond the furthest earlier end for the same app.
    SELECT *, MAX(hi) OVER (PARTITION BY app ORDER BY lo, hi
                            ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING) AS prior
    FROM clipped
)
SELECT app, CAST(MAX(1, ROUND(SUM(MAX(0, hi - MAX(lo, COALESCE(prior, lo)))) * 1000)) AS INTEGER) AS ms
FROM covered WHERE hi > lo GROUP BY app ORDER BY ms DESC, app;
