/************************************************************************************
 * Copyright (C) 2018-present E.R.P. Consultores y Asociados, C.A.                  *
 * Contributor(s): Edwin Betancourt, EdwinBetanc0urt@outlook.com                    *
 * This program is free software: you can redistribute it and/or modify             *
 * it under the terms of the GNU General Public License as published by             *
 * the Free Software Foundation, either version 2 of the License, or                *
 * (at your option) any later version.                                              *
 * This program is distributed in the hope that it will be useful,                  *
 * but WITHOUT ANY WARRANTY; without even the implied warranty of                   *
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the                     *
 * GNU General Public License for more details.                                     *
 * You should have received a copy of the GNU General Public License                *
 * along with this program. If not, see <https://www.gnu.org/licenses/>.            *
 ************************************************************************************/

package org.spin.pos.service.order;

import java.sql.Savepoint;
import java.util.List;
import java.util.logging.Level;

import org.adempiere.core.domains.models.I_C_Order;
import org.adempiere.core.domains.models.I_C_Payment;
import org.compiere.model.MInvoice;
import org.compiere.model.MOrder;
import org.compiere.model.MPOS;
import org.compiere.model.MPayment;
import org.compiere.model.MTable;
import org.compiere.model.Query;
import org.compiere.util.CLogger;
import org.compiere.util.Env;
import org.compiere.util.Trx;
import org.spin.base.util.DocumentUtil;
import org.spin.pos.service.payment.PaymentManagement;
import org.spin.pos.util.ColumnsAdded;

/**
 * Substitute orders are the drafted sales orders created from a POS return (RMA),
 * with the credit memo of the return added as a drafted payment.
 * When the cashier leaves it (reload of the browser, another order) the order and
 * its drafted payment remain as orphan records, so they are deleted:
 * - when the credit memo is used to pay another order.
 * - when the cash of the POS is closed.
 * The credit memo is not changed, so when it is not used it stays open for a next sale.
 * @author Edwin Betancourt, EdwinBetanc0urt@outlook.com, https://github.com/EdwinBetanc0urt
 */
public class SubstituteOrderManagement {

	private static CLogger log = CLogger.getCLogger(SubstituteOrderManagement.class);

	/**	Drafted substitute order (created from a return order) */
	private static final String WHERE_DRAFTED_SUBSTITUTE_ORDER = ColumnsAdded.COLUMNNAME_ECA14_Source_RMA_ID + " > 0 "
		+ "AND " + I_C_Order.COLUMNNAME_DocStatus + " = 'DR' "
		+ "AND " + I_C_Order.COLUMNNAME_Processed + " = 'N' "
		+ "AND " + I_C_Order.COLUMNNAME_Processing + " = 'N' "
	;


	/**
	 * Delete the drafted substitute orders of the return of a credit memo, when the credit
	 * memo was used to pay another order.
	 * @param paidOrder order paid with the credit memo, it is never deleted
	 * @param creditMemoId credit memo used as payment
	 * @param transactionName
	 * @return quantity of substitute orders deleted
	 */
	public static int deleteAbandonedSubstituteOrdersOfCreditMemo(MOrder paidOrder, int creditMemoId, String transactionName) {
		if (paidOrder == null || creditMemoId <= 0 || paidOrder.isReturnOrder()) {
			return 0;
		}
		MInvoice creditMemo = new MInvoice(Env.getCtx(), creditMemoId, transactionName);
		final int returnOrderId = creditMemo.getC_Order_ID();
		if (creditMemo.getC_Invoice_ID() <= 0 || returnOrderId <= 0) {
			return 0;
		}
		List<MOrder> substituteOrders = new Query(
			Env.getCtx(),
			I_C_Order.Table_Name,
			WHERE_DRAFTED_SUBSTITUTE_ORDER
				+ "AND " + ColumnsAdded.COLUMNNAME_ECA14_Source_RMA_ID + " = ? "
				+ "AND " + I_C_Order.COLUMNNAME_C_Order_ID + " <> ?",
			transactionName
		)
			.setParameters(returnOrderId, paidOrder.getC_Order_ID())
			.setClient_ID()
			.list()
		;
		return deleteSubstituteOrders(substituteOrders, transactionName);
	}


	/**
	 * Delete the drafted substitute orders of a POS, used when its cash is closed
	 * @param pos
	 * @param transactionName
	 * @return quantity of substitute orders deleted
	 */
	public static int deleteAbandonedSubstituteOrdersOfPOS(MPOS pos, String transactionName) {
		if (pos == null || pos.getC_POS_ID() <= 0) {
			return 0;
		}
		List<MOrder> substituteOrders = new Query(
			Env.getCtx(),
			I_C_Order.Table_Name,
			WHERE_DRAFTED_SUBSTITUTE_ORDER
				+ "AND " + I_C_Order.COLUMNNAME_C_POS_ID + " = ?",
			transactionName
		)
			.setParameters(pos.getC_POS_ID())
			.setClient_ID()
			.list()
		;
		return deleteSubstituteOrders(substituteOrders, transactionName);
	}


	private static int deleteSubstituteOrders(List<MOrder> substituteOrders, String transactionName) {
		if (substituteOrders == null || substituteOrders.isEmpty()) {
			return 0;
		}
		int deletedQuantity = 0;
		for (MOrder substituteOrder : substituteOrders) {
			if (deleteSubstituteOrder(substituteOrder, transactionName)) {
				deletedQuantity++;
			}
		}
		return deletedQuantity;
	}


	/**
	 * Delete a substitute order with its drafted credit memo payments, inside a savepoint,
	 * so a failure keeps the order and never breaks the sale or the cash closing.
	 * @param substituteOrder
	 * @param transactionName
	 * @return true when the order was deleted
	 */
	private static boolean deleteSubstituteOrder(MOrder substituteOrder, String transactionName) {
		if (!isAbandonedSubstituteOrder(substituteOrder, transactionName)) {
			return false;
		}
		Trx transaction = Trx.get(transactionName, false);
		Savepoint savepoint = null;
		try {
			savepoint = transaction.setSavepoint(null);
			PaymentManagement.deleteDraftPaymentsOfOrder(substituteOrder, transactionName);
			substituteOrder.deleteEx(true);
			transaction.releaseSavepoint(savepoint);
			log.info("Substitute order deleted: " + substituteOrder.getDocumentNo());
			return true;
		} catch (Exception exception) {
			log.log(Level.WARNING, "Substitute order not deleted: " + substituteOrder.getDocumentNo() + " " + exception.getLocalizedMessage(), exception);
			if (savepoint != null) {
				try {
					transaction.rollback(savepoint);
				} catch (Exception rollbackException) {
					log.log(Level.SEVERE, rollbackException.getLocalizedMessage(), rollbackException);
				}
			}
		}
		return false;
	}


	/**
	 * The substitute order is deleted only when its payments are the drafted credit memo
	 * payments, any other payment (cash, card, processed) means the cashier is using it.
	 * @param substituteOrder
	 * @param transactionName
	 * @return
	 */
	private static boolean isAbandonedSubstituteOrder(MOrder substituteOrder, String transactionName) {
		if (substituteOrder == null || substituteOrder.getC_Order_ID() <= 0
				|| !DocumentUtil.isDrafted(substituteOrder)
				|| substituteOrder.isProcessed()
				|| substituteOrder.isProcessing()
				|| substituteOrder.get_ValueAsInt(ColumnsAdded.COLUMNNAME_ECA14_Source_RMA_ID) <= 0) {
			return false;
		}
		final boolean isWithOtherPayment = new Query(
			Env.getCtx(),
			I_C_Payment.Table_Name,
			I_C_Payment.COLUMNNAME_C_Order_ID + " = ? "
				+ "AND (" + I_C_Payment.COLUMNNAME_TenderType + " <> ? "
				+ "OR " + I_C_Payment.COLUMNNAME_DocStatus + " <> 'DR' "
				+ "OR " + I_C_Payment.COLUMNNAME_Processed + " = 'Y' "
				+ "OR " + I_C_Payment.COLUMNNAME_IsOnline + " = 'Y')",
			transactionName
		)
			.setParameters(substituteOrder.getC_Order_ID(), MPayment.TENDERTYPE_CreditMemo)
			.match()
		;
		if (isWithOtherPayment) {
			return false;
		}
		//	Payment References (Refunds / Gift Cards)
		if (MTable.get(Env.getCtx(), "C_POSPaymentReference") != null) {
			final boolean isWithPaymentReference = new Query(
				Env.getCtx(),
				"C_POSPaymentReference",
				"C_Order_ID = ?",
				transactionName
			)
				.setParameters(substituteOrder.getC_Order_ID())
				.match()
			;
			if (isWithPaymentReference) {
				return false;
			}
		}
		return true;
	}

}
