package com.ecommerce.order;

import com.ecommerce.logistics.ShippingMethod;

/** openapi.yaml 的 ShippingOption */
record ShippingOptionResponse(ShippingMethod method, String name, int fee, Integer freeShippingThreshold) {
}
