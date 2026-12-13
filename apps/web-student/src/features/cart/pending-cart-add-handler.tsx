"use client";

import { toast } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useEffect, useRef } from "react";
import { type CheckoutProductLoader, loadProductForCheckout } from "@/features/checkout/api";
import type { OptionalSessionLoader } from "@/features/session/api";
import { useOptionalSession } from "@/features/session/use-optional-session";
import { type ExamAccessLoader, loadExamAccess } from "@/features/storefront/exam-access";
import { addToCart } from "./cart-lock";
import { notifyCartAddResult } from "./cart-toast";
import {
  hasConsumedAddToken,
  markConsumedAddToken,
  parsePendingCartAdd,
  stripPendingCartAddFromUrl,
} from "./pending-cart-add";

const AUTH_PATHS = new Set(["/login", "/register", "/forgot-password", "/reset-password", "/verify-email"]);

const inFlightIntentKeys = new Set<string>();

/**
 * Xử lý tham số `?addToCart=<code>` khi khách vừa đăng nhập/đăng ký và quay lại trang cũ (UNI-3291):
 * kiểm tra đúng tài khoản học viên, sản phẩm còn bán và không có đơn đang xử lý, rồi thêm đúng một lần và
 * gỡ tham số khỏi URL bằng `router.replace`.
 */
export function PendingCartAddHandler({
  loadCurrentSession,
  loadProduct = loadProductForCheckout,
  loadAccess = loadExamAccess,
}: {
  loadCurrentSession?: OptionalSessionLoader;
  loadProduct?: CheckoutProductLoader;
  loadAccess?: ExamAccessLoader;
}) {
  const t = useTranslations("cart");
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const router = useRouter();
  const handledWithoutTokenRef = useRef<string | null>(null);

  const onAuthRoute = AUTH_PATHS.has(pathname);
  const intent = onAuthRoute ? null : parsePendingCartAdd(searchParams);
  const intentCode = intent?.code ?? null;
  const intentQty = intent?.quantity ?? 1;
  const intentToken = intent?.token ?? null;
  const searchText = searchParams.toString();

  const session = useOptionalSession(loadCurrentSession, { enabled: intentCode !== null });

  useEffect(() => {
    if (!intentCode) return;
    if (session.isLoading) return;

    const cleanUrl = stripPendingCartAddFromUrl(pathname, new URLSearchParams(searchText));

    if (intentToken && hasConsumedAddToken(intentToken)) {
      router.replace(cleanUrl, { scroll: false });
      return;
    }

    if (session.isError) {
      if (intentToken) markConsumedAddToken(intentToken);
      router.replace(cleanUrl, { scroll: false });
      toast.error(t("pendingAddFailed"));
      return;
    }

    const currentSession = session.data;
    if (!currentSession) {
      // Vẫn là khách (vd. mở trực tiếp đường dẫn có tham số mà chưa đăng nhập): gỡ tham số, không thêm.
      router.replace(cleanUrl, { scroll: false });
      return;
    }

    const dedupeKey = intentToken
      ? `token:${intentToken}`
      : `anon:${currentSession.id}:${pathname}:${intentCode.toLowerCase()}:${intentQty}`;

    if (!intentToken && handledWithoutTokenRef.current === dedupeKey) {
      return;
    }
    if (inFlightIntentKeys.has(dedupeKey)) {
      return;
    }

    if (intentToken) {
      markConsumedAddToken(intentToken);
    } else {
      handledWithoutTokenRef.current = dedupeKey;
    }

    if (currentSession.access !== "EXAM") {
      router.replace(cleanUrl, { scroll: false });
      toast.warning(t("pendingAddAdmin"));
      return;
    }

    inFlightIntentKeys.add(dedupeKey);
    const code = intentCode;
    const quantity = intentQty;
    const accountId = currentSession.id;

    void (async () => {
      try {
        const [productLookup, accessResult] = await Promise.all([
          loadProduct(code),
          loadAccess([code]),
        ]);

        if (accessResult.kind === "forbidden") {
          toast.warning(t("pendingAddAdmin"));
          return;
        }

        if (productLookup.status !== "ok") {
          toast.warning(t("pendingAddUnavailable"));
          return;
        }

        const canonicalCode = productLookup.product.code;
        const accessRow = accessResult.rows.find(
          (row) => row.code.toLowerCase() === canonicalCode.toLowerCase() || row.code.toLowerCase() === code.toLowerCase(),
        );
        if (accessRow && (accessRow.state === "CHECKING" || accessRow.hasPendingFulfillment)) {
          toast.warning(t("pendingAddOrderChecking"));
          return;
        }

        const { result } = await addToCart(accountId, canonicalCode, { quantity });
        notifyCartAddResult(result, t);
      } catch {
        toast.error(t("pendingAddFailed"));
      } finally {
        inFlightIntentKeys.delete(dedupeKey);
        router.replace(cleanUrl, { scroll: false });
      }
    })();
  }, [intentCode, intentQty, intentToken, loadAccess, loadProduct, pathname, router, searchText, session.data, session.isError, session.isLoading, t]);

  return null;
}
