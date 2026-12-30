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

package org.spin.pos.service.payment;

import org.adempiere.core.domains.models.I_C_Payment;
import org.adempiere.exceptions.AdempiereException;
import org.compiere.model.MDocType;
import org.compiere.model.MOrder;
import org.compiere.model.MPOS;
import org.compiere.model.MPayment;
import org.compiere.model.MTable;
import org.compiere.model.PO;
import org.compiere.model.Query;
import org.compiere.util.DB;
import org.compiere.util.Env;
import org.spin.base.util.DocumentUtil;
import org.spin.pos.service.pos.POS;

/**
 * @author Edwin Betancourt, EdwinBetanc0urt@outlook.com, https://github.com/EdwinBetanc0urt
 * Payment Management for backend of Point Of Sales form
 */
public class PaymentManagement {

	public static boolean isOrderWithOnlinePaymentApproved(int salesOrderId) {
		if (salesOrderId <= 0) {
			return false;
		}
		MOrder salesOrder = new MOrder(Env.getCtx(), salesOrderId, null);
		return isOrderWithOnlinePaymentApproved(salesOrder);
	}

	/**
	 * Validate if the order has an online payment approved, without loading the order again
	 * @param salesOrder
	 * @return
	 */
	public static boolean isOrderWithOnlinePaymentApproved(MOrder salesOrder) {
		if (salesOrder == null || salesOrder.getC_Order_ID() <= 0) {
			return false;
		}
		// Exists Online Payment Approved
		final String sql = "SELECT 1 "
			+ "FROM C_Payment "
			+ "WHERE IsOnline = 'Y' "
			+ "AND ResponseStatus = 'A' "
			+ "AND C_Order_ID = ? "
			+ "LIMIT 1"
		;
		boolean isOnlinePaymentApproved = 1 == DB.getSQLValue(null, sql, salesOrder.getC_Order_ID());
		return isOnlinePaymentApproved;
	}

	/**
	 * Delete the drafted payments and the not processed payment references of a drafted order,
	 * used when the order is deleted from the POS to avoid orphan drafted payments.
	 * Use the same validations of delete a payment from POS.
	 * @param salesOrder
	 * @param transactionName
	 */
	public static void deleteDraftPaymentsOfOrder(MOrder salesOrder, String transactionName) {
		if (salesOrder == null || salesOrder.getC_Order_ID() <= 0) {
			return;
		}
		//	Payment References (Refunds / Gift Cards)
		if (MTable.get(Env.getCtx(), "C_POSPaymentReference") != null) {
			new Query(
				salesOrder.getCtx(),
				"C_POSPaymentReference",
				"C_Order_ID = ? AND Processed = 'N'",
				transactionName
			)
				.setParameters(salesOrder.getC_Order_ID())
				.list()
				.forEach(paymentReference -> {
					if ("G".equals(paymentReference.get_ValueAsString("TenderType"))
							&& paymentReference.get_ValueAsInt("ECA14_GiftCard_ID") > 0) {
						GiftCardManagement.unProcessingGiftCard(
							paymentReference.get_ValueAsInt("ECA14_GiftCard_ID"), true
						);
					}
					paymentReference.deleteEx(true);
				})
			;
		}
		//	Payments
		new Query(
			salesOrder.getCtx(),
			I_C_Payment.Table_Name,
			I_C_Payment.COLUMNNAME_C_Order_ID + " = ?",
			transactionName
		)
			.setParameters(salesOrder.getC_Order_ID())
			.setClient_ID()
			.<MPayment>list()
			.forEach(payment -> {
				//	Validate drafted
				if (!DocumentUtil.isDrafted(payment) || payment.isProcessed()) {
					throw new AdempiereException("@C_Payment_ID@ (" + payment.getDocumentNo() + ") @Processed@");
				}
				//	Validate online approval
				if (payment.isOnline() && "A".equals(payment.get_ValueAsString("ResponseStatus"))) {
					throw new AdempiereException("@C_Payment_ID@ (" + payment.getDocumentNo() + ") @IsOnline@ @Processed@");
				}
				if ("G".equals(payment.getTenderType())
						&& payment.get_ValueAsInt("ECA14_GiftCard_ID") > 0) {
					GiftCardManagement.unProcessingGiftCard(
						payment.get_ValueAsInt("ECA14_GiftCard_ID"), true
					);
				}
				payment.deleteEx(true);
			})
		;
	}

	public static int isOrderWithoutOnlinePaymentApproved(int salesOrderId) {
		if (salesOrderId <= 0) {
			return 0;
		}
		MOrder salesOrder = new MOrder(Env.getCtx(), salesOrderId, null);
		if (salesOrder == null || salesOrder.getC_Order_ID() <= 0) {
			return 0;
		}
		// Exists Online Payment Approved
		final String whereClause = "IsOnline = 'Y' "
			+ "AND ResponseStatus <> 'A' "
			// + "AND IsReceipt = ? "
			+ "AND C_Order_ID = ? "
		;

		int countRecords = new Query(
			Env.getCtx(),
			I_C_Payment.Table_Name,
			whereClause,
			null
		)
			.setParameters(salesOrder.getC_Order_ID())
			.count()
		;
		
		return countRecords;
	}


	public static void setDocumentType(MPOS pointOfSalesDefinition, MPayment payment, PO paymentTypeAllocation, boolean isReverse, boolean isManual, String transactionName) {
		String documentTypeColumnName = null;
		int documentTypeId = 0;
		if (isReverse && isManual){
			documentTypeColumnName = payment.isReceipt() ? "POSReverseReceiptDocType_ID" : "POSReversePaymentDocType_ID";
			documentTypeId = pointOfSalesDefinition.get_ValueAsInt(documentTypeColumnName);
		}
		if (documentTypeId <= 0) {
			documentTypeColumnName = payment.isReceipt() ? "POSCollectingDocumentType_ID" : "POSRefundDocumentType_ID";
			documentTypeId = pointOfSalesDefinition.get_ValueAsInt(documentTypeColumnName);
		}


		if (paymentTypeAllocation == null) {
			paymentTypeAllocation = POS.getPaymentMethodAllocation(
				payment.getC_PaymentMethod_ID(),
				pointOfSalesDefinition.getC_POS_ID(),
				transactionName
			);
		}
		// TODO: Validate if PaymentTypeAllocation should have revere docTypes like hte POS
		if (paymentTypeAllocation != null && !isManual) {
			if (payment.isReceipt()) {
				// TODO: Rename this column as `POSCollectingDocumentType_ID`
				if(paymentTypeAllocation.get_ValueAsInt("C_DocTypeTarget_ID") > 0) {
					documentTypeId = paymentTypeAllocation.get_ValueAsInt("C_DocTypeTarget_ID");
				}
			} else {
				if(paymentTypeAllocation.get_ValueAsBoolean("IsAllowedToRefund") && paymentTypeAllocation.get_ValueAsInt("POSRefundDocumentType_ID") > 0) {
					documentTypeId = paymentTypeAllocation.get_ValueAsInt("POSRefundDocumentType_ID");
				}
			}
		}

		if(documentTypeId > 0) {
			payment.setC_DocType_ID(documentTypeId);
		} else {
			payment.setC_DocType_ID(payment.isReceipt());
		}

		if (payment.isOnline()) {
			MDocType documentType = MDocType.get(payment.getCtx(), payment.getC_DocType_ID());
			if (documentType != null && documentType.getC_DocType_ID() > 0) {
				if (documentType.get_ColumnIndex("SP015_AllowsOnlinePayment") >= 0 && !documentType.get_ValueAsBoolean("SP015_AllowsOnlinePayment")) {
					throw new AdempiereException(
						"@C_Payment_ID@ @Online@: " + payment.isOnline() + " (@IsReceipt@: " + payment.isReceipt() + ")"
						+ " / @C_DocType_ID@ (" + documentType.toString() + ") @SP015_AllowsOnlinePayment@: " + documentType.get_ValueAsBoolean("SP015_AllowsOnlinePayment")
					);
				}
			}
		}
	}

}
