package com.ecommerce.cart;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import com.ecommerce.product.ProductStatus;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 購物車的規則（#10）。
 *
 * <p>
 * 這裡檢查庫存只是「提醒」：加入購物車不會扣庫存，別人還是可以先買走。
 * 真正保證不超賣的是建立訂單時的扣庫存（#20）。所以 GET /cart 每次都重算 available，
 * 讓前端在結帳前就能提醒使用者哪些品項不夠了。
 */
@Service
class CartService {

	/** 每個品項最多 99 件（openapi.yaml 的 Quantity） */
	static final int MAX_QUANTITY = 99;

	private final CartRepository carts;

	private final CartItemRepository items;

	CartService(CartRepository carts, CartItemRepository items) {
		this.carts = carts;
		this.items = items;
	}

	/** 還沒有購物車時回空的，不會因為只是看一下就建一台 */
	@Transactional(readOnly = true)
	CartResponse getCart(long userId) {
		return carts.findByUserId(userId).map(cart -> toResponse(cart.getId())).orElse(CartResponse.EMPTY);
	}

	@Transactional
	CartResponse addItem(long userId, long variantId, int quantity) {
		Cart cart = lockCart(userId);
		VariantState variant = findVisibleVariant(variantId);
		CartItem existing = items.findByCartIdAndVariantId(cart.getId(), variantId).orElse(null);
		int total = (existing == null ? 0 : existing.getQuantity()) + quantity;
		if (total > MAX_QUANTITY) {
			throw tooMany();
		}
		checkStock(variant, total);
		if (existing == null) {
			items.save(new CartItem(cart.getId(), variantId, total));
		}
		else {
			existing.setQuantity(total);
		}
		cart.touch();
		return toResponse(cart.getId());
	}

	@Transactional
	CartResponse setQuantity(long userId, long variantId, int quantity) {
		Cart cart = lockCart(userId);
		CartItem item = items.findByCartIdAndVariantId(cart.getId(), variantId)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "購物車裡沒有這個品項"));
		checkStock(findVisibleVariant(variantId), quantity);
		item.setQuantity(quantity);
		cart.touch();
		return toResponse(cart.getId());
	}

	@Transactional
	CartResponse removeItem(long userId, long variantId) {
		// 還沒有購物車就不用建，直接回空的
		Cart cart = carts.lockByUserId(userId).orElse(null);
		if (cart == null) {
			return CartResponse.EMPTY;
		}
		if (items.deleteItem(cart.getId(), variantId) > 0) {
			cart.touch();
		}
		return toResponse(cart.getId());
	}

	/**
	 * 合併訪客購物車。規則（openapi.yaml）：同規格相加；超過庫存就調降到庫存量；已下架或找不到的直接略過，不報錯。
	 *
	 * <p>
	 * 會員購物車裡原本就有的品項不會被調降：庫存變少時只是 available = false，讓使用者自己決定。
	 * 這裡只決定「訪客的品項能加進來多少」。
	 */
	@Transactional
	CartResponse merge(long userId, List<CartItemInput> guestItems) {
		Cart cart = lockCart(userId);

		// 訪客清單裡同一個規格出現兩次也先加起來
		Map<Long, Integer> incoming = new LinkedHashMap<>();
		for (CartItemInput input : guestItems) {
			incoming.merge(input.variantId(), input.quantity(), Integer::sum);
		}
		if (incoming.isEmpty()) {
			return toResponse(cart.getId());
		}

		Map<Long, VariantState> variants = new HashMap<>();
		for (VariantState state : carts.findVariantStates(incoming.keySet())) {
			variants.put(state.variantId(), state);
		}
		Map<Long, CartItem> existing = new HashMap<>();
		for (CartItem item : items.findByCartId(cart.getId())) {
			existing.put(item.getVariantId(), item);
		}

		boolean changed = false;
		for (Map.Entry<Long, Integer> entry : incoming.entrySet()) {
			VariantState variant = variants.get(entry.getKey());
			if (variant == null || !variant.visible() || !variant.active()) {
				continue; // 找不到、已下架、規格停用：略過
			}
			CartItem item = existing.get(entry.getKey());
			int current = item == null ? 0 : item.getQuantity();
			int target = Math.min(current + entry.getValue(), Math.min(variant.stock(), MAX_QUANTITY));
			if (target <= current) {
				continue; // 沒有庫存可以再加了（包含庫存是 0）
			}
			if (item == null) {
				items.save(new CartItem(cart.getId(), entry.getKey(), target));
			}
			else {
				item.setQuantity(target);
			}
			changed = true;
		}
		if (changed) {
			cart.touch();
		}
		return toResponse(cart.getId());
	}

	/** 拿到這個會員的購物車並鎖住，沒有就先建 */
	private Cart lockCart(long userId) {
		carts.createIfMissing(userId);
		return carts.lockByUserId(userId).orElseThrow();
	}

	/** 找不到規格，或商品不在上架中：404（對前台來說這個商品不存在） */
	private VariantState findVisibleVariant(long variantId) {
		return carts.findVariantStates(Set.of(variantId))
			.stream()
			.filter(VariantState::visible)
			.findFirst()
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "找不到這個商品規格"));
	}

	/** 規格停用或庫存不夠：409 OUT_OF_STOCK，items 告訴前端現在最多能買幾件 */
	private static void checkStock(VariantState variant, int wanted) {
		int available = variant.active() ? variant.stock() : 0;
		if (wanted > available) {
			throw new ApiException(ErrorCode.OUT_OF_STOCK, variant.active() ? "庫存不足" : "這個規格已停售")
				.with("items", List.of(Map.of("variantId", variant.variantId(), "available", available)));
		}
	}

	private static ApiException tooMany() {
		return new ApiException(ErrorCode.VALIDATION_FAILED, "每個品項最多 " + MAX_QUANTITY + " 件")
			.with("errors", List.of(Map.of("field", "quantity", "message", "購物車裡這個品項最多 " + MAX_QUANTITY + " 件")));
	}

	/** 從資料庫重新讀一次購物車，組成回應。價格、庫存、available 都是現在的值 */
	private CartResponse toResponse(long cartId) {
		List<CartLineRow> lines = carts.findLines(cartId);
		if (lines.isEmpty()) {
			return CartResponse.EMPTY;
		}
		Map<Long, String> covers = new HashMap<>();
		for (ProductCover image : carts.findImagesInOrder(lines.stream().map(CartLineRow::productId).toList())) {
			covers.putIfAbsent(image.productId(), image.url()); // 第一張是封面
		}
		int subtotal = 0;
		List<CartItemResponse> responses = new ArrayList<>(lines.size());
		for (CartLineRow line : lines) {
			int lineTotal = line.unitPrice() * line.quantity();
			subtotal += lineTotal;
			boolean available = line.productStatus() == ProductStatus.ACTIVE
					&& line.variantActive() && line.stock() >= line.quantity();
			responses.add(new CartItemResponse(line.variantId(), line.productSlug(), line.productName(),
					line.variantName(), line.sku(), covers.get(line.productId()), line.unitPrice(), line.quantity(),
					lineTotal, line.stock(), available));
		}
		return new CartResponse(responses, subtotal);
	}

}
