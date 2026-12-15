import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, mkdirSync, rmSync, writeFileSync } from "node:fs";
import os from "node:os";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

const TOOL_PATH = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "compat-mobile.mjs");

function makeBaseDoc() {
  return {
    openapi: "3.1.0",
    info: { title: "Mobile Contract Test", version: "1.0.0" },
    paths: {
      "/api/v1/items": {
        post: {
          operationId: "createItem",
          parameters: [
            {
              name: "filter",
              in: "query",
              required: false,
              schema: { type: "string", enum: ["ALL", "OPEN"] },
            },
            {
              name: "tenant",
              in: "query",
              required: true,
              schema: { type: "string" },
            },
          ],
          requestBody: {
            required: true,
            content: {
              "application/json": {
                schema: { $ref: "#/components/schemas/CreateItemRequest" },
              },
            },
          },
          responses: {
            "200": {
              description: "OK",
              content: {
                "application/json": {
                  schema: { $ref: "#/components/schemas/ItemResponse" },
                },
              },
            },
            "404": {
              description: "Not Found",
              content: {
                "application/json": {
                  schema: { $ref: "#/components/schemas/ErrorDto" },
                },
              },
            },
          },
        },
      },
      "/api/v1/shared": {
        post: {
          operationId: "syncShared",
          requestBody: {
            required: true,
            content: {
              "application/json": {
                schema: { $ref: "#/components/schemas/SharedDto" },
              },
            },
          },
          responses: {
            "200": {
              description: "OK",
              content: {
                "application/json": {
                  schema: { $ref: "#/components/schemas/SharedDto" },
                },
              },
            },
          },
        },
      },
    },
    components: {
      schemas: {
        CreateItemRequest: {
          type: "object",
          required: ["name", "status", "answer"],
          properties: {
            name: { type: "string" },
            note: { type: "string" },
            nullableTag: { type: ["string", "null"] },
            nullableObj: { anyOf: [{ $ref: "#/components/schemas/Meta" }, { type: "null" }] },
            strictTag: { type: "string" },
            strictObj: { $ref: "#/components/schemas/Meta" },
            count: { type: "integer", format: "int32" },
            status: { type: "string", enum: ["DRAFT", "PUBLISHED"] },
            answer: { $ref: "#/components/schemas/AnswerUnion" },
            altUnion: {
              oneOf: [
                { $ref: "#/components/schemas/BranchA" },
                { $ref: "#/components/schemas/BranchB" },
              ],
            },
          },
        },
        ItemResponse: {
          type: "object",
          required: ["id", "status", "answer"],
          properties: {
            id: { type: "string", format: "uuid" },
            optionalTitle: { type: "string" },
            nullableSubtitle: { type: ["string", "null"] },
            nullableMeta: { anyOf: [{ $ref: "#/components/schemas/Meta" }, { type: "null" }] },
            strictLabel: { type: "string" },
            strictMeta: { $ref: "#/components/schemas/Meta" },
            score: { type: "integer", format: "int32" },
            status: { type: "string", enum: ["PENDING", "DONE", "LEGACY"] },
            answer: { $ref: "#/components/schemas/AnswerUnion" },
            altUnion: {
              oneOf: [
                { $ref: "#/components/schemas/BranchA" },
                { $ref: "#/components/schemas/BranchB" },
              ],
            },
          },
        },
        SharedDto: {
          type: "object",
          required: ["id", "kind"],
          properties: {
            id: { type: "string" },
            optField: { type: "string" },
            nullableField: { type: ["string", "null"] },
            nonNullField: { type: "string" },
            kind: { type: "string", enum: ["A", "B"] },
          },
        },
        Meta: {
          type: "object",
          required: ["code"],
          properties: {
            code: { type: "string" },
          },
        },
        AnswerUnion: {
          type: "object",
          required: ["type"],
          properties: { type: { type: "string" } },
          discriminator: {
            propertyName: "type",
            mapping: {
              TEXT: "#/components/schemas/TextAnswer",
              CHOICE: "#/components/schemas/ChoiceAnswer",
            },
          },
        },
        TextAnswer: {
          allOf: [
            { $ref: "#/components/schemas/AnswerUnion" },
            {
              type: "object",
              required: ["text"],
              properties: { text: { type: "string" } },
            },
          ],
        },
        ChoiceAnswer: {
          allOf: [
            { $ref: "#/components/schemas/AnswerUnion" },
            {
              type: "object",
              required: ["choiceId"],
              properties: { choiceId: { type: "string" } },
            },
          ],
        },
        BranchA: {
          type: "object",
          required: ["a"],
          properties: { a: { type: "string" } },
        },
        BranchB: {
          type: "object",
          required: ["b"],
          properties: { b: { type: "string" } },
        },
        ErrorDto: {
          type: "object",
          required: ["code"],
          properties: { code: { type: "string" } },
        },
      },
    },
  };
}

function defaultMeta(id, overrides = {}) {
  return {
    id,
    platform: id.startsWith("ios") ? "IOS" : "ANDROID",
    build: id.startsWith("ios") ? 202612141332 : 26121410,
    version: "1.0.1",
    sourceSha: "07e16daf40592d9cafff30509199ca09a34c232e",
    toleratesUnknown: false,
    ...overrides,
  };
}

function runTool(t, { baselines, current, allow = null }) {
  const dir = mkdtempSync(path.join(os.tmpdir(), "thi360-compat-test-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));

  const baselinesDir = path.join(dir, "baselines");
  mkdirSync(baselinesDir, { recursive: true });

  for (const b of baselines) {
    const bDir = path.join(baselinesDir, b.dirName ?? b.id);
    mkdirSync(bDir, { recursive: true });
    if (b.meta !== undefined) {
      writeFileSync(
        path.join(bDir, "baseline.json"),
        typeof b.meta === "string" ? b.meta : JSON.stringify(b.meta, null, 2),
      );
    }
    if (b.doc !== undefined) {
      writeFileSync(
        path.join(bDir, "openapi-mobile.json"),
        typeof b.doc === "string" ? b.doc : JSON.stringify(b.doc, null, 2),
      );
    }
  }

  if (allow !== null) {
    writeFileSync(
      path.join(baselinesDir, "allow.json"),
      typeof allow === "string" ? allow : JSON.stringify(allow, null, 2),
    );
  }

  const contractPath = path.join(dir, "openapi-mobile.json");
  writeFileSync(contractPath, JSON.stringify(current, null, 2));

  try {
    const stdout = execFileSync(
      process.execPath,
      [TOOL_PATH, "--contract", contractPath, "--baselines", baselinesDir],
      { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] },
    );
    return { status: 0, stdout, stderr: "" };
  } catch (err) {
    return {
      status: err.status ?? 1,
      stdout: (err.stdout ?? "").toString(),
      stderr: (err.stderr ?? "").toString(),
    };
  }
}

function runSingleBaseline(t, mutate, metaOverrides = {}, allow = null) {
  const base = makeBaseDoc();
  const current = structuredClone(base);
  mutate(current);
  return runTool(t, {
    baselines: [{ id: "android-26121410", meta: defaultMeta("android-26121410", metaOverrides), doc: base }],
    current,
    allow,
  });
}

test("AC-2 (đỏ trước): bớt giá trị enum ở phản hồi phải xanh", (t) => {
  const res = runSingleBaseline(t, (doc) => {
    doc.components.schemas.ItemResponse.properties.status.enum = ["PENDING", "DONE"];
  });
  assert.equal(res.status, 0, `Kỳ vọng xanh khi bớt giá trị enum ở phản hồi:\n${res.stdout}\n${res.stderr}`);
});

test("AC-1 (hồi quy): trường cũ đang tùy chọn thành bắt buộc ở request phải đỏ", (t) => {
  const res = runSingleBaseline(t, (doc) => {
    doc.components.schemas.CreateItemRequest.required.push("note");
  });
  assert.equal(res.status, 1);
  assert.match(res.stdout, /android-26121410/);
  assert.match(res.stdout, /createItem/);
  assert.match(res.stdout, /note/);
});

test("AC-1: thêm tham số request bắt buộc phải đỏ", (t) => {
  const res = runSingleBaseline(t, (doc) => {
    doc.paths["/api/v1/items"].post.parameters.push({
      name: "region",
      in: "query",
      required: true,
      schema: { type: "string" },
    });
  });
  assert.equal(res.status, 1);
  assert.match(res.stdout, /android-26121410/);
  assert.match(res.stdout, /createItem/);
  assert.match(res.stdout, /region/);
});

test("AC-1: tham số request tùy chọn thành bắt buộc phải đỏ", (t) => {
  const res = runSingleBaseline(t, (doc) => {
    const param = doc.paths["/api/v1/items"].post.parameters.find((p) => p.name === "filter");
    param.required = true;
  });
  assert.equal(res.status, 1);
  assert.match(res.stdout, /android-26121410/);
  assert.match(res.stdout, /createItem/);
  assert.match(res.stdout, /filter/);
});

test("AC-1: thêm trường mới bắt buộc ở request (kể cả cho phép null) phải đỏ", (t) => {
  const res = runSingleBaseline(t, (doc) => {
    doc.components.schemas.CreateItemRequest.properties.extra = { type: ["string", "null"] };
    doc.components.schemas.CreateItemRequest.required.push("extra");
  });
  assert.equal(res.status, 1);
  assert.match(res.stdout, /createItem/);
  assert.match(res.stdout, /extra/);
});

test("AC-1: thêm trường mới bắt buộc không cho phép null ở phản hồi phải đỏ", (t) => {
  const res = runSingleBaseline(t, (doc) => {
    doc.components.schemas.ItemResponse.properties.mustHave = { type: "string" };
    doc.components.schemas.ItemResponse.required.push("mustHave");
  });
  assert.equal(res.status, 1);
  assert.match(res.stdout, /createItem/);
  assert.match(res.stdout, /mustHave/);
});

test("AC-1: trường cũ đang bắt buộc thành có thể thiếu ở phản hồi phải đỏ", (t) => {
  const res = runSingleBaseline(t, (doc) => {
    doc.components.schemas.ItemResponse.required = doc.components.schemas.ItemResponse.required.filter((r) => r !== "id");
  });
  assert.equal(res.status, 1);
  assert.match(res.stdout, /createItem/);
  assert.match(res.stdout, /id/);
});

test("AC-1: trường cũ đang nhận null thành không nhận ở request phải đỏ (cả type array và anyOf)", (t) => {
  const resScalar = runSingleBaseline(t, (doc) => {
    doc.components.schemas.CreateItemRequest.properties.nullableTag = { type: "string" };
  });
  assert.equal(resScalar.status, 1);
  assert.match(resScalar.stdout, /nullableTag/);

  const resObj = runSingleBaseline(t, (doc) => {
    doc.components.schemas.CreateItemRequest.properties.nullableObj = { $ref: "#/components/schemas/Meta" };
  });
  assert.equal(resObj.status, 1);
  assert.match(resObj.stdout, /nullableObj/);
});

test("AC-1: trường cũ đang không null thành có thể null ở phản hồi phải đỏ (cả type array và anyOf)", (t) => {
  const resScalar = runSingleBaseline(t, (doc) => {
    doc.components.schemas.ItemResponse.properties.strictLabel = { type: ["string", "null"] };
  });
  assert.equal(resScalar.status, 1);
  assert.match(resScalar.stdout, /strictLabel/);

  const resObj = runSingleBaseline(t, (doc) => {
    doc.components.schemas.ItemResponse.properties.strictMeta = {
      anyOf: [{ $ref: "#/components/schemas/Meta" }, { type: "null" }],
    };
  });
  assert.equal(resObj.status, 1);
  assert.match(resObj.stdout, /strictMeta/);
});

test("AC-1: xóa, đổi tên, đổi kiểu hoặc định dạng trường ở cả request và phản hồi phải đỏ", (t) => {
  const cases = [
    ["remove req prop", (d) => { delete d.components.schemas.CreateItemRequest.properties.note; }, /note/],
    ["remove res prop", (d) => { delete d.components.schemas.ItemResponse.properties.optionalTitle; }, /optionalTitle/],
    ["rename res prop", (d) => {
      d.components.schemas.ItemResponse.properties.titleNew = d.components.schemas.ItemResponse.properties.optionalTitle;
      delete d.components.schemas.ItemResponse.properties.optionalTitle;
    }, /optionalTitle/],
    ["change req type", (d) => { d.components.schemas.CreateItemRequest.properties.count = { type: "string" }; }, /count/],
    ["change res type", (d) => { d.components.schemas.ItemResponse.properties.score = { type: "string" }; }, /score/],
    ["change req format", (d) => { d.components.schemas.CreateItemRequest.properties.count = { type: "integer", format: "int64" }; }, /count/],
    ["change res format", (d) => { d.components.schemas.ItemResponse.properties.score = { type: "integer", format: "int64" }; }, /score/],
  ];
  for (const [label, fn, pattern] of cases) {
    const res = runSingleBaseline(t, fn);
    assert.equal(res.status, 1, `Kỳ vọng đỏ cho ${label}:\n${res.stdout}`);
    assert.match(res.stdout, pattern, `Thiếu tên trường cho ${label}:\n${res.stdout}`);
  }
});

test("AC-1: bớt giá trị enum hoặc loại phân nhánh ở request phải đỏ", (t) => {
  const resEnum = runSingleBaseline(t, (doc) => {
    doc.components.schemas.CreateItemRequest.properties.status.enum = ["DRAFT"];
  });
  assert.equal(resEnum.status, 1);
  assert.match(resEnum.stdout, /status/);

  const resDisc = runSingleBaseline(t, (doc) => {
    delete doc.components.schemas.AnswerUnion.discriminator.mapping.CHOICE;
  });
  assert.equal(resDisc.status, 1);
  assert.match(resDisc.stdout, /CHOICE/);

  const resOneOf = runSingleBaseline(t, (doc) => {
    doc.components.schemas.CreateItemRequest.properties.altUnion.oneOf = [
      { $ref: "#/components/schemas/BranchA" },
    ];
  });
  assert.equal(resOneOf.status, 1);
  assert.match(resOneOf.stdout, /altUnion/);
});

test("AC-1 & AC-2: thêm giá trị enum hoặc loại phân nhánh ở phản hồi đỏ với toleratesUnknown=false, xanh với true", (t) => {
  const addResEnum = (doc) => {
    doc.components.schemas.ItemResponse.properties.status.enum.push("ARCHIVED");
  };
  const rFalse = runSingleBaseline(t, addResEnum, { toleratesUnknown: false });
  assert.equal(rFalse.status, 1);
  assert.match(rFalse.stdout, /android-26121410/);
  assert.match(rFalse.stdout, /createItem/);
  assert.match(rFalse.stdout, /status/);

  const rTrue = runSingleBaseline(t, addResEnum, { toleratesUnknown: true });
  assert.equal(rTrue.status, 0, `Kỳ vọng xanh khi toleratesUnknown=true:\n${rTrue.stdout}`);

  const addResDisc = (doc) => {
    doc.components.schemas.AudioAnswer = {
      allOf: [
        { $ref: "#/components/schemas/AnswerUnion" },
        { type: "object", properties: { url: { type: "string" } } },
      ],
    };
    doc.components.schemas.AnswerUnion.discriminator.mapping.AUDIO = "#/components/schemas/AudioAnswer";
  };
  assert.equal(runSingleBaseline(t, addResDisc, { toleratesUnknown: false }).status, 1);
  assert.equal(runSingleBaseline(t, addResDisc, { toleratesUnknown: true }).status, 0);

  const addResOneOf = (doc) => {
    doc.components.schemas.BranchC = { type: "object", properties: { c: { type: "string" } } };
    doc.components.schemas.ItemResponse.properties.altUnion.oneOf.push({ $ref: "#/components/schemas/BranchC" });
  };
  assert.equal(runSingleBaseline(t, addResOneOf, { toleratesUnknown: false }).status, 1);
  assert.equal(runSingleBaseline(t, addResOneOf, { toleratesUnknown: true }).status, 0);
});

test("AC-1: xóa thao tác và đổi mã trạng thái HTTP phải đỏ", (t) => {
  const resDelOp = runSingleBaseline(t, (doc) => {
    delete doc.paths["/api/v1/items"];
  });
  assert.equal(resDelOp.status, 1);
  assert.match(resDelOp.stdout, /createItem/);

  const resStatus = runSingleBaseline(t, (doc) => {
    doc.paths["/api/v1/items"].post.responses["201"] = doc.paths["/api/v1/items"].post.responses["200"];
    delete doc.paths["/api/v1/items"].post.responses["200"];
  });
  assert.equal(resStatus.status, 1);
  assert.match(resStatus.stdout, /createItem/);
  assert.match(resStatus.stdout, /200/);
});

test("AC-1: schema dùng ở cả request lẫn phản hồi phải đạt cả hai cột", (t) => {
  // Tùy chọn -> bắt buộc: phản hồi Được, nhưng request Đỏ => Đỏ
  const optToReq = runSingleBaseline(t, (doc) => {
    doc.components.schemas.SharedDto.required.push("optField");
  });
  assert.equal(optToReq.status, 1);
  assert.match(optToReq.stdout, /syncShared/);
  assert.match(optToReq.stdout, /optField/);

  // Bắt buộc -> tùy chọn: request Được, nhưng phản hồi Đỏ => Đỏ
  const reqToOpt = runSingleBaseline(t, (doc) => {
    doc.components.schemas.SharedDto.required = doc.components.schemas.SharedDto.required.filter((r) => r !== "id");
  });
  assert.equal(reqToOpt.status, 1);
  assert.match(reqToOpt.stdout, /syncShared/);
  assert.match(reqToOpt.stdout, /id/);

  // Nullable -> non-null: phản hồi Được, nhưng request Đỏ => Đỏ
  const nullToNon = runSingleBaseline(t, (doc) => {
    doc.components.schemas.SharedDto.properties.nullableField = { type: "string" };
  });
  assert.equal(nullToNon.status, 1);
  assert.match(nullToNon.stdout, /nullableField/);

  // Non-null -> nullable: request Được, nhưng phản hồi Đỏ => Đỏ
  const nonToNull = runSingleBaseline(t, (doc) => {
    doc.components.schemas.SharedDto.properties.nonNullField = { type: ["string", "null"] };
  });
  assert.equal(nonToNull.status, 1);
  assert.match(nonToNull.stdout, /nonNullField/);

  // Bớt enum: phản hồi Được, nhưng request Đỏ => Đỏ
  const remEnum = runSingleBaseline(t, (doc) => {
    doc.components.schemas.SharedDto.properties.kind.enum = ["A"];
  });
  assert.equal(remEnum.status, 1);
  assert.match(remEnum.stdout, /kind/);

  // Thêm enum: request Được; phản hồi Đỏ nếu toleratesUnknown=false, Xanh nếu true
  const addEnum = (doc) => {
    doc.components.schemas.SharedDto.properties.kind.enum.push("C");
  };
  assert.equal(runSingleBaseline(t, addEnum, { toleratesUnknown: false }).status, 1);
  assert.equal(runSingleBaseline(t, addEnum, { toleratesUnknown: true }).status, 0);
});

test("AC-2: mọi ô Được của ma trận R-1 đều xanh", (t) => {
  const res = runSingleBaseline(t, (doc) => {
    // Thêm thao tác mới
    doc.paths["/api/v1/new-endpoint"] = {
      get: {
        operationId: "getNewThing",
        responses: { "200": { description: "OK" } },
      },
    };
    // Đánh dấu deprecated + sửa description
    doc.paths["/api/v1/items"].post.deprecated = true;
    doc.paths["/api/v1/items"].post.summary = "Updated summary";
    // Request: thêm tham số tùy chọn, tham số bắt buộc thành tùy chọn, thêm enum ở param
    doc.paths["/api/v1/items"].post.parameters.push({
      name: "cursor",
      in: "query",
      required: false,
      schema: { type: "string" },
    });
    const tenantParam = doc.paths["/api/v1/items"].post.parameters.find((p) => p.name === "tenant");
    tenantParam.required = false;
    const filterParam = doc.paths["/api/v1/items"].post.parameters.find((p) => p.name === "filter");
    filterParam.schema.enum.push("CLOSED");
    // Request: thêm trường tùy chọn, bắt buộc thành tùy chọn, không null thành có thể null, thêm enum
    const req = doc.components.schemas.CreateItemRequest;
    req.properties.extraOpt = { type: "string" };
    req.required = req.required.filter((r) => r !== "name");
    req.properties.strictTag = { type: ["string", "null"] };
    req.properties.strictObj = { anyOf: [{ $ref: "#/components/schemas/Meta" }, { type: "null" }] };
    req.properties.status.enum.push("ARCHIVED");
    // Request: thêm loại phân nhánh ở oneOf
    doc.components.schemas.BranchC = { type: "object", properties: { c: { type: "string" } } };
    req.properties.altUnion.oneOf.push({ $ref: "#/components/schemas/BranchC" });

    // Response: thêm trường tùy chọn, thêm trường bắt buộc cho phép null (type array & anyOf)
    const resp = doc.components.schemas.ItemResponse;
    resp.properties.extraOptRes = { type: "string" };
    resp.properties.newReqNullScalar = { type: ["string", "null"] };
    resp.properties.newReqNullObj = { anyOf: [{ $ref: "#/components/schemas/Meta" }, { type: "null" }] };
    resp.required.push("newReqNullScalar", "newReqNullObj");
    // Response: trường cũ tùy chọn thành bắt buộc
    resp.required.push("optionalTitle");
    // Response: trường cũ nhận null thành không nhận
    resp.properties.nullableSubtitle = { type: "string" };
    resp.properties.nullableMeta = { $ref: "#/components/schemas/Meta" };
    // Response: bớt giá trị enum và bớt loại phân nhánh
    resp.properties.status.enum = ["PENDING", "DONE"];
    resp.properties.altUnion.oneOf = [{ $ref: "#/components/schemas/BranchA" }];
  });
  assert.equal(res.status, 0, `Kỳ vọng mọi ô Được đều xanh:\n${res.stdout}\n${res.stderr}`);
});

test("AC-3: allow.json khớp thì xanh, lệch 1 ký tự ở after thì đỏ, mục không khớp báo mục thừa", (t) => {
  const mutate = (doc) => {
    doc.components.schemas.ItemResponse.properties.score = { type: "integer", format: "int64" };
  };
  const validAllow = {
    entries: [
      {
        baseline: "android-26121410",
        operation: "createItem",
        change: "response:200:content:application/json:property:score:format:changed",
        before: "int32",
        after: "int64",
        reason: "Thử nghiệm ngoại lệ khớp chính xác",
        test: "ItemCompatIT",
      },
    ],
  };
  const ok = runSingleBaseline(t, mutate, {}, validAllow);
  assert.equal(ok.status, 0, `Kỳ vọng xanh khi allowlist khớp:\n${ok.stdout}\n${ok.stderr}`);

  const alteredAfter = structuredClone(validAllow);
  alteredAfter.entries[0].after = "int65";
  const badAfter = runSingleBaseline(t, mutate, {}, alteredAfter);
  assert.equal(badAfter.status, 1, "Đổi 1 ký tự ở after phải đỏ");

  const stale = runSingleBaseline(t, () => {}, {}, validAllow);
  assert.equal(stale.status, 1, "Mục thừa trong allow.json phải đỏ");
  assert.match(stale.stdout, /mục thừa/i);
});

test("AC-3: xóa một thư mục mốc thì công cụ chạy với mốc còn lại, không sửa mã", (t) => {
  const baseA = makeBaseDoc();
  const baseB = makeBaseDoc();
  const current = structuredClone(baseA);
  current.components.schemas.ItemResponse.properties.status.enum.push("NEW_STATUS");

  // Với 2 mốc: android (toleratesUnknown=false) đỏ, ios (toleratesUnknown=true) xanh => tổng đỏ
  const withBoth = runTool(t, {
    baselines: [
      { id: "android-26121410", meta: defaultMeta("android-26121410", { toleratesUnknown: false }), doc: baseA },
      { id: "ios-202612141332", meta: defaultMeta("ios-202612141332", { toleratesUnknown: true }), doc: baseB },
    ],
    current,
  });
  assert.equal(withBoth.status, 1);
  assert.match(withBoth.stdout, /android-26121410/);

  // Xóa thư mục mốc android => chỉ còn ios (toleratesUnknown=true) => xanh
  const afterDelete = runTool(t, {
    baselines: [
      { id: "ios-202612141332", meta: defaultMeta("ios-202612141332", { toleratesUnknown: true }), doc: baseB },
    ],
    current,
  });
  assert.equal(afterDelete.status, 0, `Sau khi xóa mốc đỏ phải xanh:\n${afterDelete.stdout}`);
});

test("AC-3: thư mục mốc rỗng hoặc hỏng trả exit 2", (t) => {
  const base = makeBaseDoc();

  const emptyRes = runTool(t, { baselines: [], current: base });
  assert.equal(emptyRes.status, 2);

  const missingContract = runTool(t, {
    baselines: [{ id: "android-26121410", meta: defaultMeta("android-26121410") }],
    current: base,
  });
  assert.equal(missingContract.status, 2);

  const missingMeta = runTool(t, {
    baselines: [{ id: "android-26121410", doc: base }],
    current: base,
  });
  assert.equal(missingMeta.status, 2);

  const badId = runTool(t, {
    baselines: [{ dirName: "android-26121410", id: "android-26121410", meta: defaultMeta("wrong-id"), doc: base }],
    current: base,
  });
  assert.equal(badId.status, 2);

  const badBool = runTool(t, {
    baselines: [{ id: "android-26121410", meta: defaultMeta("android-26121410", { toleratesUnknown: "no" }), doc: base }],
    current: base,
  });
  assert.equal(badBool.status, 2);
});

test("AC-1: sửa trường bên trong nhánh con của discriminator bị chặn và không báo trùng", (t) => {
  const res = runSingleBaseline(t, (doc) => {
    doc.components.schemas.TextAnswer.allOf[1].properties.text = { type: "integer" };
  });
  assert.equal(res.status, 1);
  assert.match(res.stdout, /TextAnswer|TEXT/);
  assert.match(res.stdout, /text/);
  // AnswerUnion dùng ở cả requestBody và response 200 của createItem -> đúng 2 dòng REJECTED (1 request + 1 response), không lặp chéo qua subtype
  const rejectedLines = res.stdout.split(/\r?\n/).filter((l) => l.includes("[REJECTED]"));
  assert.equal(rejectedLines.length, 2, `Không được lặp qua nhánh con:\n${res.stdout}`);
});

test("AC-1 & AC-2: hỗ trợ chuẩn OpenAPI 3.0 nullable: true theo đúng chiều request và phản hồi", (t) => {
  const base = makeBaseDoc();
  base.components.schemas.CreateItemRequest.properties.legacyNull = { type: "string", nullable: true };
  base.components.schemas.ItemResponse.properties.legacyNull = { type: "string", nullable: true };

  // Request: nullable -> non-null => Đỏ
  const reqTighten = structuredClone(base);
  reqTighten.components.schemas.CreateItemRequest.properties.legacyNull = { type: "string" };
  assert.equal(
    runTool(t, {
      baselines: [{ id: "android-26121410", meta: defaultMeta("android-26121410"), doc: base }],
      current: reqTighten,
    }).status,
    1,
  );

  // Response: nullable -> non-null => Xanh
  const resTighten = structuredClone(base);
  resTighten.components.schemas.ItemResponse.properties.legacyNull = { type: "string" };
  assert.equal(
    runTool(t, {
      baselines: [{ id: "android-26121410", meta: defaultMeta("android-26121410"), doc: base }],
      current: resTighten,
    }).status,
    0,
  );
});
