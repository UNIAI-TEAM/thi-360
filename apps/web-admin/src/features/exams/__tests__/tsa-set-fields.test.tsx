import { fireEvent, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { applyBlockPatch } from "../components/block-form";
import { readSetFields, SetFields, setFieldsToBlockPatch, type SetFieldsValue } from "../subject-forms/tsa/set-fields";
import type { QuestionBlock } from "../types";
import fixture from "./fixtures/tsa-set-fields.json";

describe("tsa/set-fields: hàm thuần đọc và tạo patch (AC-10)", () => {
  it.each(fixture.cases)("case $name: readSetFields và setFieldsToBlockPatch khớp fixture", ({ block, fields, expectedPatch }) => {
    const source = block as unknown as QuestionBlock;
    const read = readSetFields(source);
    expect(read).toEqual(fields);

    const patch = setFieldsToBlockPatch(fields as SetFieldsValue);
    expect(patch).toMatchObject(expectedPatch);

    const applied = applyBlockPatch(source, patch);
    expect(applied.slots).toEqual(source.slots);
    expect(applied.childConditions).toEqual(source.childConditions);
    expect(applied.tagCodes).toEqual(source.tagCodes);
    expect(applied.knowledgeScope).toEqual(source.knowledgeScope);
    expect(applied.matrix).toEqual(source.matrix);
  });

  it("chuyển đổi khoảng một giá trị ↔ cố định setCount/setSize và không xóa điều kiện", () => {
    const fixedBlock = fixture.cases[0]!.block as unknown as QuestionBlock;
    const asRange = setFieldsToBlockPatch({
      setCountMin: 2,
      setCountMax: 2,
      setSizeMin: 3,
      setSizeMax: 5,
      questionCount: 8,
    });
    expect(asRange).toEqual({
      setCount: null,
      setSize: null,
      questionCount: 8,
      setCountRange: { min: 2, max: 2 },
      setSizeRange: { min: 3, max: 5 },
    });

    const appliedRange = applyBlockPatch(fixedBlock, asRange);
    expect(appliedRange.slots).toEqual(fixedBlock.slots);
    expect(appliedRange.childConditions).toEqual(fixedBlock.childConditions);
    expect(appliedRange.tagCodes).toEqual(fixedBlock.tagCodes);

    const backFixed = setFieldsToBlockPatch({
      setCountMin: 2,
      setCountMax: 2,
      setSizeMin: 3,
      setSizeMax: 3,
      questionCount: 8,
    });
    expect(backFixed).toEqual({
      setCount: 2,
      setSize: 3,
      questionCount: 6,
      setCountRange: undefined,
      setSizeRange: undefined,
    });
    const appliedFixed = applyBlockPatch(appliedRange, backFixed);
    expect(appliedFixed.setCountRange).toBeUndefined();
    expect(appliedFixed.setSizeRange).toBeUndefined();
    expect(appliedFixed.slots).toEqual(fixedBlock.slots);
    expect(appliedFixed.childConditions).toEqual(fixedBlock.childConditions);
  });
});

describe("tsa/set-fields: thành phần SetFields dùng chung (AC-10)", () => {
  it("hiển thị đủ khoảng số chùm, cỡ chùm, tổng câu con và gọi onChange khi nhập (vi)", async () => {
    const user = userEvent.setup();
    const changes: SetFieldsValue[] = [];
    const initial: SetFieldsValue = {
      setCountMin: 2,
      setCountMax: 3,
      setSizeMin: 3,
      setSizeMax: 5,
      questionCount: 13,
    };

    function Controlled() {
      const [val, setVal] = useState(initial);
      return (
        <SetFields
          value={val}
          onChange={(next) => {
            changes.push(next);
            setVal(next);
          }}
          idPrefix="sci-set"
        />
      );
    }

    const { container } = renderWithProviders(<Controlled />);

    expect(screen.getByRole("textbox", { name: "Số chùm tối thiểu" })).toHaveValue("2");
    expect(screen.getByRole("textbox", { name: "Số chùm tối đa" })).toHaveValue("3");
    expect(screen.getByRole("textbox", { name: "Cỡ chùm tối thiểu" })).toHaveValue("3");
    expect(screen.getByRole("textbox", { name: "Cỡ chùm tối đa" })).toHaveValue("5");
    expect(screen.getByRole("textbox", { name: "Tổng số câu con" })).toHaveValue("13");
    expect(container.textContent).not.toMatch(/Vật lí|Hóa học|Sinh học|Toán|Đọc hiểu/);

    const totalInput = screen.getByRole("textbox", { name: "Tổng số câu con" });
    await user.clear(totalInput);
    await user.type(totalInput, "14");
    expect(changes.at(-1)).toEqual({ ...initial, questionCount: 14 });
  });

  it("hỗ trợ readOnly, lỗi theo từng ô và bản tiếng Anh", () => {
    const onChange = vi.fn();
    renderWithProviders(
      <SetFields
        value={{ setCountMin: 2, setCountMax: 1, setSizeMin: 3, setSizeMax: 5, questionCount: 0 }}
        onChange={onChange}
        readOnly
        errors={{ setCountMax: "Max must be >= min", questionCount: "Total must be > 0" }}
      />,
      { locale: "en", messages: en },
    );

    const maxSet = screen.getByRole("textbox", { name: "Maximum sets" });
    const total = screen.getByRole("textbox", { name: "Total sub-questions" });
    expect(maxSet).toHaveAttribute("readonly");
    expect(maxSet).toHaveAttribute("aria-readonly", "true");
    expect(maxSet).toBeInvalid();
    expect(maxSet).toHaveAccessibleDescription("Max must be >= min");
    expect(total).toBeInvalid();
    expect(total).toHaveAccessibleDescription("Total must be > 0");
    expect(screen.getAllByRole("alert")).toHaveLength(2);

    fireEvent.change(total, { target: { value: "10" } });
    expect(onChange).not.toHaveBeenCalled();
  });

  it("chuỗi không phải số nguyên từ 0 báo lên cha một lần, sửa đúng thì báo hết lỗi; giá trị cũ giữ nguyên", async () => {
    const user = userEvent.setup();
    const invalid: Array<[string, boolean, string]> = [];
    const changes: SetFieldsValue[] = [];
    const value: SetFieldsValue = { setCountMin: 2, setCountMax: 3, setSizeMin: 3, setSizeMax: 5, questionCount: 13 };
    renderWithProviders(<SetFields value={value} onChange={(next) => changes.push(next)} onInvalidChange={(...args) => invalid.push(args)} />);
    const field = screen.getByRole("textbox", { name: "Số chùm tối thiểu" });
    await user.type(field, ".5");
    expect(invalid).toEqual([["setCountMin", true, "2."]]);
    expect(changes).toEqual([]);
    await user.type(field, "{Backspace}{Backspace}");
    expect(invalid).toEqual([["setCountMin", true, "2."], ["setCountMin", false, "2"]]);
  });
});
