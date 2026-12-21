-- Firefox stores measured view time in milliseconds. Use origin metadata only.
-- A record spanning local midnight has no reliable split between those days.
WITH days(day, lo, hi) AS (VALUES $days),
domains AS (
    SELECT d.day, m.total_view_time AS elapsed,
           lower(rtrim(substr(o.host,1,instr(o.host || ':',':')-1),'.')) AS host
    FROM days d JOIN moz_places_metadata m ON m.created_at >= d.lo AND m.created_at < d.hi
    JOIN moz_places p ON p.id = m.place_id
    JOIN moz_origins o ON o.id = p.origin_id
    WHERE m.updated_at <= d.hi AND typeof(m.total_view_time) = 'integer'
      AND m.total_view_time BETWEEN 1 AND m.updated_at - m.created_at
      AND o.prefix IN ('http://','https://') AND instr(o.host,char(0)) = 0
      AND o.host NOT GLOB '*[^a-zA-Z0-9.:-]*'
      AND substr(o.host,instr(o.host || ':',':')+1) NOT GLOB '*[^0-9]*'
)
SELECT day, host, SUM(elapsed) AS ms
FROM domains WHERE length(host) BETWEEN 3 AND 253 AND host LIKE '%.%'
GROUP BY day, host ORDER BY day, ms DESC, host;
