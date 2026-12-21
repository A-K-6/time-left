-- Day boundaries are Unix milliseconds. Chromium stores microseconds since 1601.
-- The duration of an open tab is only a boundary check, never the measured time.
WITH days(day, lo, hi) AS (VALUES $days),
visits_here AS (
    SELECT d.day, c.total_foreground_duration AS us,
           CASE WHEN substr(u.url,1,8)='https://' THEN substr(u.url,9)
                WHEN substr(u.url,1,7)='http://' THEN substr(u.url,8) END AS address
    FROM days d JOIN visits v
      ON v.visit_time >= (d.lo + 11644473600000) * 1000
     AND v.visit_time < (d.hi + 11644473600000) * 1000
    JOIN context_annotations c ON c.visit_id = v.id
    JOIN urls u ON u.id = v.url
    LEFT JOIN visit_source s ON s.id = v.id
    WHERE v.originator_cache_guid = '' AND (s.id IS NULL OR s.source = 1)
      AND typeof(c.total_foreground_duration) = 'integer' AND c.total_foreground_duration > 0
      AND typeof(v.visit_duration) = 'integer' AND v.visit_duration >= 0
      AND v.visit_time + MAX(v.visit_duration, c.total_foreground_duration)
          <= (d.hi + 11644473600000) * 1000
), origins AS (
    SELECT day, us, substr(address,1,instr(address,'/')-1) AS authority
    FROM visits_here WHERE instr(address,'/') > 1
), domains AS (
    SELECT day, us, lower(rtrim(substr(authority,1,instr(authority || ':',':')-1),'.')) AS host
    FROM origins
    WHERE authority NOT GLOB '*[^a-zA-Z0-9.:-]*' AND instr(authority,char(0)) = 0
      AND substr(authority,instr(authority || ':',':')+1) NOT GLOB '*[^0-9]*'
)
SELECT day, host, SUM(us) / 1000 AS ms
FROM domains WHERE length(host) BETWEEN 3 AND 253 AND host LIKE '%.%'
GROUP BY day, host HAVING ms > 0 ORDER BY day, ms DESC, host;
