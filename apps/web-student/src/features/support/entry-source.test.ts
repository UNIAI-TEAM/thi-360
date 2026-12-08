import { afterEach, expect, it, vi } from "vitest";
import * as history from "@/features/attempt-history/api";
import * as results from "@/features/attempt-result/api";
import * as orders from "@/features/orders/api";
import { readEntrySource } from "./entry-source";

afterEach(() => vi.restoreAllMocks());
it("reads the original history page and returns only a matching completed attempt", async () => {
  const id = crypto.randomUUID();
  const read = vi.spyOn(history, "loadAttemptHistory").mockResolvedValue({page:2, size:20, totalPages:3,totalItems:42,
    items:[{attemptId:id, examName:"Visible exam", action:"VIEW_RESULT"}, {attemptId:"running", action:"CONTINUE"}]});
  const from = "/history?kind=HSA&page=3";
  expect(await readEntrySource("owner","ATTEMPT",id,from)).toBe("Visible exam");
  expect(read).toHaveBeenCalledWith({kind:"HSA",page:2,size:20});
  expect(await readEntrySource("owner","ATTEMPT","running",from)).toBeNull();
  expect(await readEntrySource("owner","ATTEMPT","other",from)).toBeNull();
});
it("ignores result return paths and does not treat a rejected order read as permission", async () => {
  const attempt = crypto.randomUUID(), revision = crypto.randomUUID();
  const read = vi.spyOn(results,"loadOfficialResultRevision");
  expect(await readEntrySource("owner","RESULT",revision,"/attempts/" + attempt + "/result")).toBeNull();
  expect(read).not.toHaveBeenCalled();
  vi.spyOn(orders,"loadMyOrderDetail").mockRejectedValue(new Error("unavailable"));
  await expect(readEntrySource("owner","ORDER","id1","/account/orders/DH1")).rejects.toThrow("unavailable");
});
