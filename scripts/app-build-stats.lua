-- Thong ke so hoc vien phan biet theo nen tang va build app trong mot khoang ngay (gio Viet Nam).
-- Cach chay:
--   redis-cli --raw --eval scripts/app-build-stats.lua , 2026-11-16 2026-12-15
--   redis-cli --raw --eval scripts/app-build-stats.lua , 2026-11-16 2026-12-15 android:26121410 ios:202612141332
--
-- ARGV[1]: tu ngay (YYYY-MM-DD, bao gom)
-- ARGV[2]: den ngay (YYYY-MM-DD, bao gom)
-- ARGV[3..]: danh sach build can hop voi nhom khong ro (dinh dang <android|ios>:<build>, cach nhau boi dau phay hoac tham so rieng)

local KEY_PREFIX = 'thi360:app-build:'
local MAX_RANGE_DAYS = 366
local DIRECT_PFCOUNT_LIMIT = 1000

local function is_leap(year)
  return (year % 4 == 0 and year % 100 ~= 0) or (year % 400 == 0)
end

local function days_in_month(year, month)
  if month == 2 then
    return is_leap(year) and 29 or 28
  end
  if month == 4 or month == 6 or month == 9 or month == 11 then
    return 30
  end
  return 31
end

local function parse_date(raw)
  if type(raw) ~= 'string' then
    return nil
  end
  local ys, ms, ds = string.match(raw, '^(%d%d%d%d)%-(%d%d)%-(%d%d)$')
  if not ys then
    return nil
  end
  local y = tonumber(ys)
  local m = tonumber(ms)
  local d = tonumber(ds)
  if m < 1 or m > 12 or d < 1 or d > days_in_month(y, m) then
    return nil
  end
  return { y = y, m = m, d = d, str = raw }
end

local function next_date(dt)
  local y, m, d = dt.y, dt.m, dt.d + 1
  if d > days_in_month(y, m) then
    d = 1
    m = m + 1
    if m > 12 then
      m = 1
      y = y + 1
    end
  end
  return { y = y, m = m, d = d, str = string.format('%04d-%02d-%02d', y, m, d) }
end

local function parse_selected_builds(argv)
  local list = {}
  local seen = {}
  for i = 3, #argv do
    local rawArg = argv[i]
    if type(rawArg) == 'string' then
      for token in string.gmatch(rawArg, '[^,%s]+') do
        local plat, build = string.match(token, '^([A-Za-z]+):([1-9][0-9]*)$')
        if not plat or not build then
          return nil, 'ERR invalid build selector: ' .. token
        end
        local lowerPlat = string.lower(plat)
        if lowerPlat ~= 'android' and lowerPlat ~= 'ios' then
          return nil, 'ERR invalid platform in build selector: ' .. token
        end
        local normalized = lowerPlat .. ':' .. build
        if not seen[normalized] then
          seen[normalized] = true
          table.insert(list, normalized)
        end
      end
    end
  end
  table.sort(list)
  return list, nil
end

local function pfcount_union(keys, tempKeySuffix)
  local n = #keys
  if n == 0 then
    return 0
  end
  if n <= DIRECT_PFCOUNT_LIMIT then
    return redis.call('PFCOUNT', unpack(keys))
  end
  local now = redis.call('TIME')
  local tempKey = KEY_PREFIX .. '_tmp_stats:' .. now[1] .. ':' .. now[2] .. ':' .. tempKeySuffix
  redis.call('DEL', tempKey)
  local idx = 1
  while idx <= n do
    local stop = idx + DIRECT_PFCOUNT_LIMIT - 1
    if stop > n then
      stop = n
    end
    local chunk = {}
    for j = idx, stop do
      table.insert(chunk, keys[j])
    end
    redis.call('PFMERGE', tempKey, unpack(chunk))
    idx = stop + 1
  end
  local count = redis.call('PFCOUNT', tempKey)
  redis.call('DEL', tempKey)
  return count
end

if #ARGV < 2 then
  return redis.error_reply('ERR expected arguments: <from-YYYY-MM-DD> <to-YYYY-MM-DD> [platform:build ...]')
end

local fromDt = parse_date(ARGV[1])
local toDt = parse_date(ARGV[2])
if not fromDt or not toDt then
  return redis.error_reply('ERR invalid date format, expected YYYY-MM-DD')
end
if fromDt.str > toDt.str then
  return redis.error_reply('ERR fromDate must be <= toDate')
end

local selectedBuilds, buildErr = parse_selected_builds(ARGV)
if buildErr then
  return redis.error_reply(buildErr)
end

local dates = {}
local cur = fromDt
while true do
  table.insert(dates, cur.str)
  if #dates > MAX_RANGE_DAYS then
    return redis.error_reply('ERR date range exceeds ' .. MAX_RANGE_DAYS .. ' days')
  end
  if cur.str == toDt.str then
    break
  end
  cur = next_date(cur)
end

local daysWithData = 0
local allKeys = {}
local unknownKeys = {}
local keysByBuild = {}

for _, day in ipairs(dates) do
  local dayKey = KEY_PREFIX .. day
  local members = redis.call('SMEMBERS', dayKey)
  if #members > 0 then
    daysWithData = daysWithData + 1
    for _, member in ipairs(members) do
      local hllKey = dayKey .. ':' .. member
      table.insert(allKeys, hllKey)
      if string.sub(member, -8) == ':unknown' then
        table.insert(unknownKeys, hllKey)
      else
        local bucket = keysByBuild[member]
        if not bucket then
          bucket = {}
          keysByBuild[member] = bucket
        end
        table.insert(bucket, hllKey)
      end
    end
  end
end

local totalDistinct = pfcount_union(allKeys, 'total')
local unknownDistinct = pfcount_union(unknownKeys, 'unknown')

local buildNames = {}
for name, _ in pairs(keysByBuild) do
  table.insert(buildNames, name)
end
table.sort(buildNames)

local buildJsonParts = {}
for idx, name in ipairs(buildNames) do
  local plat, buildStr = string.match(name, '^([^:]+):(.+)$')
  local count = pfcount_union(keysByBuild[name], 'b' .. idx)
  table.insert(
    buildJsonParts,
    '{"platform":"' .. string.upper(plat) .. '","build":' .. buildStr .. ',"distinctUsers":' .. tostring(count) .. '}'
  )
end

local selectedUnionKeys = {}
for _, k in ipairs(unknownKeys) do
  table.insert(selectedUnionKeys, k)
end
local selectedJsonParts = {}
for _, sel in ipairs(selectedBuilds) do
  local plat, buildStr = string.match(sel, '^([^:]+):(.+)$')
  table.insert(selectedJsonParts, '"' .. string.upper(plat) .. ':' .. buildStr .. '"')
  local bucket = keysByBuild[sel]
  if bucket then
    for _, k in ipairs(bucket) do
      table.insert(selectedUnionKeys, k)
    end
  end
end
local selectedWithUnknownDistinct = pfcount_union(selectedUnionKeys, 'sel')

local json = '{'
  .. '"fromDate":"' .. fromDt.str .. '",'
  .. '"toDate":"' .. toDt.str .. '",'
  .. '"requestedDays":' .. tostring(#dates) .. ','
  .. '"daysWithData":' .. tostring(daysWithData) .. ','
  .. '"totalDistinct":' .. tostring(totalDistinct) .. ','
  .. '"unknownDistinct":' .. tostring(unknownDistinct) .. ','
  .. '"builds":[' .. table.concat(buildJsonParts, ',') .. '],'
  .. '"selectedBuilds":[' .. table.concat(selectedJsonParts, ',') .. '],'
  .. '"selectedWithUnknownDistinct":' .. tostring(selectedWithUnknownDistinct)
  .. '}'

return json
