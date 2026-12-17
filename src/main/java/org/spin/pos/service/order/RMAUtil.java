/*************************************************************************************
 * Product: Adempiere ERP & CRM Smart Business Solution                              *
 * This program is free software; you can redistribute it and/or modify it    		 *
 * under the terms version 2 or later of the GNU General Public License as published *
 * by the Free Software Foundation. This program is distributed in the hope   		 *
 * that it will be useful, but WITHOUT ANY WARRANTY; without even the implied 		 *
 * warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.           		 *
 * See the GNU General Public License for more details.                       		 *
 * You should have received a copy of the GNU General Public License along    		 *
 * with this program; if not, write to the Free Software Foundation, Inc.,    		 *
 * 59 Temple Place, Suite 330, Boston, MA 02111-1307 USA.                     		 *
 * For the text or an alternative of this public license, you may reach us    		 *
 * Copyright (C) 2012-2018 E.R.P. Consultores y Asociados, S.A. All Rights Reserved. *
 * Contributor(s): Yamel Senih www.erpya.com				  		                 *
 *************************************************************************************/
package org.spin.pos.service.order;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

import org.adempiere.core.domains.models.I_C_Invoice;
import org.adempiere.core.domains.models.I_C_InvoiceLine;
import org.adempiere.core.domains.models.I_C_Order;
import org.adempiere.core.domains.models.I_C_OrderLine;
import org.adempiere.core.domains.models.I_M_InOut;
import org.adempiere.core.domains.models.I_M_InOutLine;
import org.adempiere.exceptions.AdempiereException;
import org.compiere.model.MDocType;
import org.compiere.model.MInOut;
import org.compiere.model.MInOutLine;
import org.compiere.model.MInvoice;
import org.compiere.model.MInvoiceLine;
import org.compiere.model.MOrder;
import org.compiere.model.MOrderLine;
import org.compiere.model.MPOS;
import org.compiere.model.MPayment;
import org.compiere.model.MRefList;
import org.compiere.model.MTable;
import org.compiere.model.MUOM;
import org.compiere.model.PO;
import org.compiere.model.Query;
import org.compiere.process.DocAction;
import org.compiere.util.DB;
import org.compiere.util.Env;
import org.compiere.util.Msg;
import org.compiere.util.Trx;
import org.spin.base.util.DocumentUtil;
import org.spin.pos.service.payment.PaymentManagement;
import org.spin.pos.util.ColumnsAdded;
import org.spin.store.model.MCPaymentMethod;

/**
 * A util class for change values for documents
 * @author Yamel Senih, ysenih@erpya.com , http://www.erpya.com
 */
public class RMAUtil {

	public static MOrder validateAndGetRMA(int rmaId) {
		return validateAndGetRMA(rmaId, null);
	}
	public static MOrder validateAndGetRMA(int rmaId, String transactionName) {
		if (rmaId <= 0) {
			throw new AdempiereException("@FillMandatory@ @M_RMA_ID@");
		}
		MOrder rma = new MOrder(Env.getCtx(), rmaId, transactionName);
		if (rma == null || rma.getC_Order_ID() <= 0) {
			throw new AdempiereException("@M_RMA_ID@ (" + rmaId + ") @NotFound@");
		}
		return rma;
	}

	/**
	 * SQL condition for C_Order: the target document type is a return material order (RMA).
	 * Orders created from a RMA (exchange) or copied orders are sales orders and must be excluded
	 */
	public static final String WHERE_IS_RETURN_ORDER = "EXISTS(SELECT 1 FROM C_DocType dt "
		+ "WHERE dt.C_DocType_ID = C_Order.C_DocTypeTarget_ID "
		+ "AND dt.DocSubTypeSO = '" + MDocType.DOCSUBTYPESO_ReturnMaterial + "')";

	/**
	 * SQL condition for C_Order: the order is not an order created from a RMA (exchange).
	 * Before the fix of OrderUtil#copyOrder an exchange inherited ECA14_Source_Order_ID of its RMA,
	 * so the returns and reverses of a sales order must exclude them. Only the exchanges are excluded:
	 * a return (or reverse) with another target document type keeps counting as a return
	 */
	public static final String WHERE_IS_NOT_ORDER_FROM_RMA = "(C_Order." + ColumnsAdded.COLUMNNAME_ECA14_Source_RMA_ID + " IS NULL "
		+ "OR " + WHERE_IS_RETURN_ORDER + ")";

	/**
	 * Get a readable reference of the order for messages: document no, document type and status
	 * @param order
	 * @return
	 */
	private static String getOrderReference(MOrder order) {
		MDocType documentType = MDocType.get(order.getCtx(), order.getC_DocTypeTarget_ID());
		String documentTypeName = documentType == null ? "" : documentType.getName();
		String documentStatusName = MRefList.getListName(order.getCtx(), MOrder.DOCSTATUS_AD_Reference_ID, order.getDocStatus());
		return order.getDocumentNo()
			+ " (@C_DocTypeTarget_ID@: " + documentTypeName
			+ ", @DocStatus@: " + documentStatusName + ")"
		;
	}

	/**
	 * Validate that a new target document type keeps the nature of the order: a sales order
	 * can not be changed to a return material document type and a return (RMA or reverse)
	 * can not be changed to a sales document type, because it would be completed as a new sale
	 * of the returned products, with its shipment and invoice
	 * @param order
	 * @param documentTypeId new target document type
	 */
	public static void validateDocumentTypeChange(MOrder order, int documentTypeId) {
		if (documentTypeId <= 0 || documentTypeId == order.getC_DocTypeTarget_ID()) {
			return;
		}
		MDocType documentType = MDocType.get(order.getCtx(), documentTypeId);
		if (documentType == null || documentType.getC_DocType_ID() <= 0) {
			throw new AdempiereException("@C_DocTypeTarget_ID@ @NotFound@");
		}
		final boolean isReturnDocumentType = MDocType.DOCSUBTYPESO_ReturnMaterial.equals(documentType.getDocSubTypeSO());
		if (order.isReturnOrder() != isReturnDocumentType) {
			throw new AdempiereException(
				"@ActionNotAllowedHere@: @C_DocTypeTarget_ID@ " + documentType.getName() + " @NotValid@, "
				+ (order.isReturnOrder() ? "@M_RMA_ID@ " : "@C_Order_ID@ ") + getOrderReference(order)
			);
		}
	}

	/**
	 * Validate that the sales order can be returned, with the specific reason when it cannot
	 * @param sourceOrder
	 */
	public static void validateSourceOrderForReturn(MOrder sourceOrder) {
		if (sourceOrder.isReturnOrder()) {
			throw new AdempiereException(
				"@ActionNotAllowedHere@: @C_Order_ID@ " + getOrderReference(sourceOrder) + " @NotValid@, @M_RMA_ID@"
			);
		}
		if (DocumentUtil.isDrafted(sourceOrder) || DocumentUtil.isClosed(sourceOrder)) {
			throw new AdempiereException(
				"@ActionNotAllowedHere@: @C_Order_ID@ " + getOrderReference(sourceOrder)
			);
		}
		if (!OrderUtil.isValidOrder(sourceOrder)) {
			throw new AdempiereException(
				"@ActionNotAllowedHere@: @C_Order_ID@ " + getOrderReference(sourceOrder) + " @NotValid@"
			);
		}
	}

	/**
	 * Validate that the return order (RMA) can still be changed, with the specific reason when it cannot
	 * @param returnOrder
	 */
	public static void validateOpenReturnOrder(MOrder returnOrder) {
		if (!returnOrder.isReturnOrder() || !OrderUtil.isValidOrder(returnOrder)) {
			throw new AdempiereException(
				"@ActionNotAllowedHere@: @C_Order_ID@ " + getOrderReference(returnOrder) + " @NotValid@, @M_RMA_ID@"
			);
		}
		if (DocumentUtil.isCompleted(returnOrder) || DocumentUtil.isClosed(returnOrder)) {
			throw new AdempiereException(
				"@ActionNotAllowedHere@: @M_RMA_ID@ " + getOrderReference(returnOrder) + " @Processed@"
			);
		}
	}

	/**
	 * Message when the source order line has no quantity left to return
	 * @param sourceOrderLine
	 * @param returnableQuantity quantity delivered or invoiced of the source line
	 * @param returnedQuantity quantity already returned of the source line
	 * @return
	 */
	public static String getNoQuantityToReturnMessage(MOrderLine sourceOrderLine, BigDecimal returnableQuantity, BigDecimal returnedQuantity) {
		String lineName = sourceOrderLine.getM_Product_ID() > 0
			? sourceOrderLine.getProduct().getValue() + " - " + sourceOrderLine.getProduct().getName()
			: sourceOrderLine.getC_Charge_ID() > 0 ? sourceOrderLine.getC_Charge().getName() : String.valueOf(sourceOrderLine.getLine())
		;
		return "@QtyAvailable@ = 0: " + lineName
			+ " (@QtyDelivered@ / @QtyInvoiced@: " + Optional.ofNullable(returnableQuantity).orElse(Env.ZERO).stripTrailingZeros().toPlainString()
			+ ", @QtyReturned@: " + Optional.ofNullable(returnedQuantity).orElse(Env.ZERO).stripTrailingZeros().toPlainString() + ")"
		;
	}

	/**
	 * Lock the order row until the transaction ends and reload it, a concurrent request
	 * (double click or retry) waits here and then reads the committed state instead of a stale one
	 * @param order
	 * @param transactionName
	 */
	public static void lockAndReload(MOrder order, String transactionName) {
		order.set_TrxName(transactionName);
		DB.getDatabase().forUpdate(order, 0);
		order.load(transactionName);
	}

	/**
	 * Validate that the return order does not have a completed document of the table yet
	 * @param returnOrder
	 * @param tableName C_Invoice or M_InOut
	 * @param transactionName
	 */
	private static void validateNotGenerated(MOrder returnOrder, String tableName, String transactionName) {
		PO document = new Query(
			returnOrder.getCtx(),
			tableName,
			"C_Order_ID = ? AND DocStatus IN('CO','CL')",
			transactionName
		)
			.setParameters(returnOrder.getC_Order_ID())
			.setClient_ID()
			.first()
		;
		if(document != null && document.get_ID() > 0) {
			throw new AdempiereException(
				"@M_RMA_ID@ (" + returnOrder.getDocumentNo() + ") @Processed@: "
				+ "@" + tableName + "_ID@ " + document.get_ValueAsString("DocumentNo")
			);
		}
	}


	/**
	 * Get Default document Type
	 * @param pointOfSales
	 * @param salesOrderDocumentTypeId
	 * @return
	 */
	public static int getReturnDocumentTypeId(int posId, int sessionPosId, int salesOrderDocumentTypeId) {
		MPOS pointOfSales = new MPOS(Env.getCtx(), posId, null);
		final String TABLE_NAME = "C_POSDocumentTypeAllocation";
		if(MTable.getTable_ID(TABLE_NAME) <= 0) {
			return pointOfSales.get_ValueAsInt("C_DocTypeRMA_ID");
		}
		//	Get from current sales order document type
		PO documentTypeAllocation = new Query(
			Env.getCtx(),
			TABLE_NAME,
			"C_POS_ID IN(?, ?) AND C_DocType_ID = ?",
			null
		)
			.setParameters(pointOfSales.getC_POS_ID(), sessionPosId, salesOrderDocumentTypeId)
			.setClient_ID()
			.setOnlyActiveRecords(true)
			.first()
		;
		int returnDocumentTypeId = 0;
		if(documentTypeAllocation == null 
				|| documentTypeAllocation.get_ID() <= 0) {
			returnDocumentTypeId = pointOfSales.get_ValueAsInt("C_DocTypeRMA_ID");
		} else {
			returnDocumentTypeId = documentTypeAllocation.get_ValueAsInt("POSReturnDocumentType_ID");
		}
		if(returnDocumentTypeId <= 0) {
			throw new AdempiereException("@C_DocTypeRMA_ID@ @NotFound@");
		}
		//	
		return returnDocumentTypeId;
	}


	/**
	 * Get Invoice Line Reference
	 * @param sourceOrderLine
	 * @param transactionName
	 * @return
	 */
	public static int getInvoiceLineReferenceId(MOrderLine sourceOrderLine, String transactionName) {
		return new Query(
			sourceOrderLine.getCtx(),
			I_C_InvoiceLine.Table_Name,
			"C_OrderLine_ID = ?",
			transactionName
		)
			.setParameters(sourceOrderLine.getC_OrderLine_ID())
			.setClient_ID()
			.firstId()
		;
	}

	/**
	 * Get Shipment reference
	 * @param sourceOrderLine
	 * @param transactionName
	 * @return
	 */
	public static int getShipmentLineReferenceId(MOrderLine sourceOrderLine, String transactionName) {
		return new Query(
			sourceOrderLine.getCtx(),
			I_M_InOutLine.Table_Name,
			"C_OrderLine_ID = ? "
				+ "AND EXISTS(SELECT 1 FROM M_InOut io "
					+ "WHERE io.M_InOut_ID = M_InOutLine.M_InOut_ID "
					+ "AND io.DocStatus IN ('CO','CL') "
					+ "AND io.MovementType = 'C-')",
			transactionName
		)
			.setParameters(sourceOrderLine.getC_OrderLine_ID())
			.setClient_ID()
			.setOrderBy(I_M_InOutLine.COLUMNNAME_M_InOutLine_ID)
			.firstId()
		;
	}

	/**
	 * Get the quantity of the source order line that can be returned, in the line UOM (QtyEntered):
	 * the delivered quantity when the source order has deliveries, otherwise the invoiced quantity
	 * @param sourceOrderLine
	 * @param transactionName
	 * @return
	 */
	public static BigDecimal getReturnableSourceQuantity(MOrderLine sourceOrderLine, String transactionName) {
		BigDecimal quantity = OrderUtil.isDelivered(sourceOrderLine.getC_Order_ID(), transactionName)
			? sourceOrderLine.getQtyDelivered()
			: sourceOrderLine.getQtyInvoiced()
		;
		quantity = Optional.ofNullable(quantity).orElse(Env.ZERO);
		BigDecimal quantityOrdered = sourceOrderLine.getQtyOrdered();
		BigDecimal quantityEntered = sourceOrderLine.getQtyEntered();
		// QtyDelivered/QtyInvoiced are in product UOM, convert to the line UOM
		if (quantityOrdered != null && quantityOrdered.signum() != 0
				&& quantityEntered != null && quantityEntered.compareTo(quantityOrdered) != 0) {
			int precision = MUOM.getPrecision(sourceOrderLine.getCtx(), sourceOrderLine.getC_UOM_ID());
			quantity = quantity.multiply(quantityEntered)
				.divide(quantityOrdered, precision, RoundingMode.HALF_UP)
			;
		}
		return quantity;
	}


    /**
     * Create return order from source order
     * @param pos
     * @param sourceOrder
     * @param transactionName
     * @return
     */
    public static MOrder copyRMAFromOrder(MPOS pos, MOrder sourceOrder, String transactionName) {
    	MOrder returnOrder = new MOrder (sourceOrder.getCtx(), 0, transactionName);
		returnOrder.set_TrxName(transactionName);
		PO.copyValues(sourceOrder, returnOrder, false);
		//
		returnOrder.setDocStatus (DocAction.STATUS_Drafted);		//	Draft
		returnOrder.setDocAction(DocAction.ACTION_Complete);
		//
		returnOrder.setIsSelected (false);
		returnOrder.setDateOrdered(OrderUtil.getToday());
		returnOrder.setDateAcct(OrderUtil.getToday());
		returnOrder.setDatePromised(OrderUtil.getToday());	//	assumption
		returnOrder.setDatePrinted(null);
		returnOrder.setIsPrinted (false);
		//
		returnOrder.setIsApproved (false);
		returnOrder.setIsCreditApproved(false);
		returnOrder.setC_Payment_ID(0);
		returnOrder.setC_CashLine_ID(0);
		//	Amounts are updated  when adding lines
		returnOrder.setGrandTotal(Env.ZERO);
		returnOrder.setTotalLines(Env.ZERO);
		//
		returnOrder.setIsDelivered(false);
		returnOrder.setIsInvoiced(false);
		returnOrder.setIsSelfService(false);
		returnOrder.setIsTransferred (false);
		returnOrder.setPosted (false);
		returnOrder.setProcessed (false);
		returnOrder.setAD_Org_ID(pos.getAD_Org_ID());
		returnOrder.setM_Warehouse_ID(pos.getM_Warehouse_ID());
		//	A return of an order created from a RMA (exchange) is not an order created from a RMA
		returnOrder.set_ValueOfColumn(ColumnsAdded.COLUMNNAME_ECA14_Source_RMA_ID, null);
		returnOrder.saveEx(sourceOrder.get_TrxName());

		//	Set Document base for return
		int targetDocumentTypeId = RMAUtil.getReturnDocumentTypeId(sourceOrder.getC_POS_ID(), pos.getC_POS_ID(), sourceOrder.getC_DocTypeTarget_ID());
		if (targetDocumentTypeId <= 0) {
			targetDocumentTypeId = MDocType.getDocTypeBaseOnSubType(
				sourceOrder.getAD_Org_ID(),
				MDocType.DOCBASETYPE_SalesOrder,
				MDocType.DOCSUBTYPESO_ReturnMaterial
			);
		}
		returnOrder.setC_DocTypeTarget_ID(targetDocumentTypeId);

        //	Set references
		returnOrder.setC_POS_ID(pos.getC_POS_ID());
		returnOrder.setC_BPartner_ID(sourceOrder.getC_BPartner_ID());
		returnOrder.set_ValueOfColumn(ColumnsAdded.COLUMNNAME_ECA14_Source_Order_ID, sourceOrder.getC_Order_ID());
		returnOrder.setProcessed(false);
		//	
		OrderUtil.copyAccountDimensions(sourceOrder, returnOrder);
		returnOrder.setM_PriceList_ID(sourceOrder.getM_PriceList_ID());
		returnOrder.saveEx();
		return returnOrder;
    }

    /**
     * Copy a order line and create a new instance for RMA Line
     * @param rma
     * @param sourcerOrderLine
     * @param transactionName
     * @return
     */
    public static MOrderLine copyRMALineFromOrder(MOrder rma, MOrderLine sourcerOrderLine, String transactionName) {
    	MOrderLine returnOrderLine = new MOrderLine(rma);
		if (sourcerOrderLine.getM_Product_ID() > 0) {
			returnOrderLine.setM_Product_ID(sourcerOrderLine.getM_Product_ID());
			if(sourcerOrderLine.getM_AttributeSetInstance_ID() > 0) {
				returnOrderLine.setM_AttributeSetInstance_ID(sourcerOrderLine.getM_AttributeSetInstance_ID());
			}
		} else if(sourcerOrderLine.getC_Charge_ID() != 0) {
			returnOrderLine.setC_Charge_ID(sourcerOrderLine.getC_Charge_ID());
		}
		//	
		OrderUtil.copyAccountDimensions(sourcerOrderLine, returnOrderLine);
		//	Set quantity
		returnOrderLine.setQty(sourcerOrderLine.getQtyEntered());
		returnOrderLine.setQtyOrdered(sourcerOrderLine.getQtyOrdered());
		returnOrderLine.setC_UOM_ID(sourcerOrderLine.getC_UOM_ID());
		returnOrderLine.setPriceList(sourcerOrderLine.getPriceList());
		returnOrderLine.setPriceEntered(sourcerOrderLine.getPriceEntered());
		returnOrderLine.setPriceActual(sourcerOrderLine.getPriceActual());
		returnOrderLine.setC_Tax_ID(sourcerOrderLine.getC_Tax_ID());
		returnOrderLine.set_ValueOfColumn(ColumnsAdded.COLUMNNAME_ECA14_Source_OrderLine_ID, sourcerOrderLine.getC_OrderLine_ID());
		//	Foreign references
		int invoioceLineId = RMAUtil.getInvoiceLineReferenceId(sourcerOrderLine, transactionName);
		if(invoioceLineId > 0) {
			returnOrderLine.setRef_InvoiceLine_ID(invoioceLineId);
		}
		int shipmentLineId = RMAUtil.getShipmentLineReferenceId(sourcerOrderLine, transactionName);
		if(shipmentLineId > 0) {
			returnOrderLine.setRef_InOutLine_ID(shipmentLineId);
		}
		return returnOrderLine;
	}

	/**
	 * Reverse all payments
	 * @param pos
	 * @param sourceOrder
	 * @param returnOrder
	 * @param transactionName
	 */
	public static void createReversedPayments(MPOS pos, MOrder sourceOrder, MOrder returnOrder, boolean isManualDocument, String transactionName) {
		MPayment.getOfOrder(sourceOrder).forEach(sourcePayment -> {
			MPayment returnPayment = new MPayment(sourceOrder.getCtx(), 0, transactionName);
			PO.copyValues(sourcePayment, returnPayment);
			returnPayment.setC_Invoice_ID(-1);
			returnPayment.setDateTrx(OrderUtil.getToday());
			returnPayment.setDateAcct(OrderUtil.getToday());
			returnPayment.addDescription(Msg.parseTranslation(sourceOrder.getCtx(), " @From@ " + sourcePayment.getDocumentNo() + " @of@ @C_Order_ID@ " + sourceOrder.getDocumentNo()));
			returnPayment.setIsReceipt(!sourcePayment.isReceipt());
			returnPayment.setPayAmt(sourcePayment.getPayAmt());
			returnPayment.setDocAction(DocAction.ACTION_Complete);
			returnPayment.setDocStatus(DocAction.STATUS_Drafted);
			returnPayment.setC_Order_ID(returnOrder.getC_Order_ID());
			returnPayment.setIsPrepayment(sourcePayment.isPrepayment());
			if (isManualDocument) {
				// Force all reversed payments to cash for manual document returns
				returnPayment.setIsOnline(false);
				returnPayment.setR_PnRef(null);
				returnPayment.setR_PnRef_DC(null);
				returnPayment.set_ValueOfColumn("ResponseStatus", null);
				returnPayment.set_ValueOfColumn("NextRequestTime", 0);
				returnPayment.set_ValueOfColumn("ResponseMessage", null);
				returnPayment.set_ValueOfColumn("ResponseCode", null);
				returnPayment.setIsApproved(false);
				returnPayment.setR_AuthCode(null);
				returnPayment.setR_Info(null);
				returnPayment.setR_RespMsg(null);
				returnPayment.setR_Result(null);
				returnPayment.setTenderType(MPayment.TENDERTYPE_Cash);
				returnPayment.setC_BankAccount_ID(pos.getC_BankAccount_ID());
				String whereClause = "TenderType = ?";
				int paymentMethodId = new Query(returnPayment.getCtx(), MCPaymentMethod.Table_Name, whereClause, transactionName)
					.setParameters(MPayment.TENDERTYPE_Cash)
					.setOnlyActiveRecords(true)
					.setClient_ID()
					.firstId();
				if (paymentMethodId > 0) {
					returnPayment.setC_PaymentMethod_ID(paymentMethodId);
				}
			} else if (sourcePayment.isOnline()) {
				returnPayment.setIsOnline(true);
				returnPayment.setR_PnRef_DC(sourcePayment.getR_PnRef_DC());
				returnPayment.setR_PnRef(null);
				returnPayment.set_ValueOfColumn("ResponseStatus", null);
				returnPayment.set_ValueOfColumn("NextRequestTime", 0);
				returnPayment.set_ValueOfColumn("ResponseMessage", null);
				returnPayment.set_ValueOfColumn("ResponseCode", null);
				returnPayment.setIsApproved(false);
				returnPayment.setR_AuthCode(null);
				returnPayment.setR_Info(null);
				returnPayment.setR_RespMsg(null);
				returnPayment.setR_Result(null);
			}

			//	Document Type
			PaymentManagement.setDocumentType(
				pos,
				returnPayment,
				null,
				true,
				isManualDocument,
				transactionName
			);

			returnPayment.saveEx();
		});
	}

	/**
	 * Generate Credit Memo from Return Order
	 * @param returnOrder
	 * @param transactionName
	 */
	public static MInvoice generateCreditMemoFromRMA(MOrder returnOrder, String transactionName) {
		if(!OrderUtil.isInvoiced(returnOrder.get_ValueAsInt(ColumnsAdded.COLUMNNAME_ECA14_Source_Order_ID), transactionName)) {
			return null;
		}
		//	Avoid a second credit memo for the same return order
		validateNotGenerated(returnOrder, I_C_Invoice.Table_Name, transactionName);
		MInvoice invoice = new MInvoice (returnOrder, 0, OrderUtil.getToday());
		invoice.setC_POS_ID(returnOrder.getC_POS_ID());
		invoice.saveEx();
		//	Convert Lines
		new Query(returnOrder.getCtx(), I_C_OrderLine.Table_Name, "C_Order_ID = ?", transactionName)
			.setParameters(returnOrder.getC_Order_ID())
			.setClient_ID()
			.getIDsAsList()
			.forEach(returnOrderLineId -> {
				MOrderLine returnOrderLine = new MOrderLine(returnOrder.getCtx(), returnOrderLineId, transactionName);
				MInvoiceLine line = new MInvoiceLine (invoice);
				line.setOrderLine(returnOrderLine);
				line.setQtyEntered(returnOrderLine.getQtyEntered());
				line.setQtyInvoiced(returnOrderLine.getQtyOrdered());
				line.setLine(returnOrderLine.getLine());
				line.saveEx();
		});
		if(!invoice.processIt(MOrder.DOCACTION_Complete)) {
			throw new AdempiereException(invoice.getProcessMsg());
		}
		invoice.saveEx();
		returnOrder.setIsInvoiced(true);
		returnOrder.set_ValueOfColumn("AssignedSalesRep_ID", null);
		returnOrder.saveEx();
		return invoice;
	}

    /**
     * Generate Return from Return Order
     * @param returnOrder
     * @param transactionName
     */
    public static void generateReturnFromRMA(MOrder returnOrder, String transactionName) {
    	if(!OrderUtil.isDelivered(returnOrder.get_ValueAsInt(ColumnsAdded.COLUMNNAME_ECA14_Source_Order_ID), transactionName)) {
    		return;
    	}
    	//	Avoid a second customer return for the same return order
    	validateNotGenerated(returnOrder, I_M_InOut.Table_Name, transactionName);
    	MInOut shipment = new MInOut (returnOrder, 0, OrderUtil.getToday());
    	shipment.setC_POS_ID(returnOrder.getC_POS_ID());
		shipment.setM_Warehouse_ID(returnOrder.getM_Warehouse_ID());	//	sets Org too
		shipment.saveEx();
		//	Convert Lines
		new Query(returnOrder.getCtx(), I_C_OrderLine.Table_Name, "C_Order_ID = ?", transactionName)
			.setParameters(returnOrder.getC_Order_ID())
			.setClient_ID()
			.getIDsAsList()
			.forEach(returnOrderLineId -> {
				MOrderLine returnOrderLine = new MOrderLine(returnOrder.getCtx(), returnOrderLineId, transactionName);
				MInOutLine line = new MInOutLine (shipment);
				line.setOrderLine(returnOrderLine, 0, Env.ZERO);
				line.setQtyEntered(returnOrderLine.getQtyEntered());
				line.setMovementQty(returnOrderLine.getQtyOrdered());
				line.setLine(returnOrderLine.getLine());
				line.saveEx();
		});
		if(!shipment.processIt(MOrder.DOCACTION_Complete)) {
        	throw new AdempiereException(shipment.getProcessMsg());
        }
		returnOrder.setIsDelivered(true);
		shipment.saveEx();
    }

    /**
     * Create all lines from order
     * @param sourceOrder
     * @param returnOrder
     * @param transactionName
     */
    public static void createReturnOrderLines(MOrder sourceOrder, MOrder returnOrder, String transactionName) {
    	new Query(sourceOrder.getCtx(), I_C_OrderLine.Table_Name, "C_Order_ID = ?", transactionName)
    		.setParameters(sourceOrder.getC_Order_ID())
    		.setClient_ID()
    		.getIDsAsList()
    		.forEach(sourceOrderLineId -> {
    			MOrderLine sourcerOrderLine = new MOrderLine(sourceOrder.getCtx(), sourceOrderLineId, transactionName);
				//	Create new Invoice Line
				MOrderLine returnOrderLine = new MOrderLine(returnOrder);
				if (sourcerOrderLine.getM_Product_ID() > 0) {
					returnOrderLine.setM_Product_ID(sourcerOrderLine.getM_Product_ID());
					if(sourcerOrderLine.getM_AttributeSetInstance_ID() > 0) {
						returnOrderLine.setM_AttributeSetInstance_ID(sourcerOrderLine.getM_AttributeSetInstance_ID());
					}
				} else if(sourcerOrderLine.getC_Charge_ID() != 0) {
					returnOrderLine.setC_Charge_ID(sourcerOrderLine.getC_Charge_ID());
				}
				//	
				OrderUtil.copyAccountDimensions(sourcerOrderLine, returnOrderLine);
				//	Set quantity
				returnOrderLine.setQty(sourcerOrderLine.getQtyEntered());
				returnOrderLine.setQtyOrdered(sourcerOrderLine.getQtyOrdered());
				returnOrderLine.setC_UOM_ID(sourcerOrderLine.getC_UOM_ID());
				returnOrderLine.setPriceList(sourcerOrderLine.getPriceList());
				returnOrderLine.setPriceEntered(sourcerOrderLine.getPriceEntered());
				returnOrderLine.setPriceActual(sourcerOrderLine.getPriceActual());
				returnOrderLine.setC_Tax_ID(sourcerOrderLine.getC_Tax_ID());
				returnOrderLine.setRef_OrderLine_ID(sourceOrderLineId);
				//	Foreign references
				int invoioceLineId = RMAUtil.getInvoiceLineReferenceId(sourcerOrderLine, transactionName);
				if(invoioceLineId > 0) {
					returnOrderLine.setRef_InvoiceLine_ID(invoioceLineId);
				}
				int shipmentLineId = RMAUtil.getShipmentLineReferenceId(sourcerOrderLine, transactionName);
				if(shipmentLineId > 0) {
					returnOrderLine.setRef_InOutLine_ID(shipmentLineId);
				}
				//	Save
				returnOrderLine.saveEx(transactionName);
    		});
    }

    /**
     * Create all lines from order
     * @param sourceOrder
     * @param returnOrder
     * @param transactionName
     */
    public static void copyRMALinesFromOrder(MOrder sourceOrder, MOrder returnOrder, String transactionName) {
    	new Query(sourceOrder.getCtx(), I_C_OrderLine.Table_Name, "C_Order_ID = ?", transactionName)
    		.setParameters(sourceOrder.getC_Order_ID())
    		.setClient_ID()
    		.getIDsAsList()
    		.forEach(sourceOrderLineId -> {
    			MOrderLine sourcerOrderLine = new MOrderLine(sourceOrder.getCtx(), sourceOrderLineId, transactionName);
    			BigDecimal returnableQuantity = getReturnableSourceQuantity(sourcerOrderLine, transactionName);
    			BigDecimal availableQuantity = getAvailableQuantityForReturn(sourcerOrderLine.getC_OrderLine_ID(), returnableQuantity, returnableQuantity);
    			if(availableQuantity.compareTo(Env.ZERO) > 0) {
    				//	Create new Invoice Line
    				MOrderLine returnOrderLine = RMAUtil.copyRMALineFromOrder(returnOrder, sourcerOrderLine, transactionName);
    				OrderUtil.updateUomAndQuantity(returnOrderLine, returnOrderLine.getC_UOM_ID(), availableQuantity);
    			}
    		});
    }

    /**
     * Get Available Quantity for Return Order
     * @param sourceOrderLineId
     * @param sourceQuantity
     * @param quantityToReturn
     * @return
     */
    public static BigDecimal getAvailableQuantityForReturn(int sourceOrderLineId, BigDecimal sourceQuantity, BigDecimal quantityToReturn) {
    	BigDecimal pendingQuantity = getPendingQuantityToReturn(sourceQuantity, getReturnedQuantity(sourceOrderLineId));
    	return getQuantityToReturn(pendingQuantity, quantityToReturn);
    }
    
    public static BigDecimal getAvailableQuantityForReturn(int sourceOrderLineId, int rmaLineId, BigDecimal sourceQuantity, BigDecimal quantityToReturn) {
    	BigDecimal pendingQuantity = getPendingQuantityToReturn(sourceQuantity, getReturnedQuantityExcludeRMA(sourceOrderLineId, rmaLineId));
    	return getQuantityToReturn(pendingQuantity, quantityToReturn);
    }

    /**
     * Quantity of the source line still pending to return: the returnable quantity (delivered or invoiced,
     * see {@link #getReturnableSourceQuantity}) less the returned quantity; zero or negative when there is nothing to return.
     * Single calculation used to list, add and update the lines of a return
     * @param returnableQuantity
     * @param returnedQuantity
     * @return
     */
    public static BigDecimal getPendingQuantityToReturn(BigDecimal returnableQuantity, BigDecimal returnedQuantity) {
    	return Optional.ofNullable(returnableQuantity).orElse(Env.ZERO)
    		.subtract(Optional.ofNullable(returnedQuantity).orElse(Env.ZERO))
    	;
    }

    /**
     * Quantity to set on the return line: the requested quantity limited by the pending quantity
     * @param pendingQuantity
     * @param quantityToReturn
     * @return
     */
    private static BigDecimal getQuantityToReturn(BigDecimal pendingQuantity, BigDecimal quantityToReturn) {
    	if(pendingQuantity.compareTo(quantityToReturn) <= 0) {
    		return pendingQuantity;
    	}
    	return quantityToReturn;
    }

    /**
     * Returned quantity (product UOM) of the source line by the status of each return order:
     * a completed or closed return keeps its delivered or invoiced quantity, because closing it sets
     * QtyOrdered to QtyDelivered (zero when the credit memo has no customer return);
     * an open return keeps its ordered quantity; voided or reversed returns are ignored.
     * Lines of a return by product link the source line by ECA14_Source_OrderLine_ID and
     * lines of a reverse sales transaction by Ref_OrderLine_ID, both are counted
     */
    private static final String RETURNED_QUANTITY_SQL = "SELECT COALESCE(SUM("
    		+ "CASE WHEN o.DocStatus IN('CO','CL') THEN GREATEST(l.QtyDelivered, l.QtyInvoiced) "
    		+ "ELSE l.QtyOrdered END), 0) "
    		+ "FROM C_OrderLine l "
    		+ "INNER JOIN C_Order o ON(o.C_Order_ID = l.C_Order_ID) "
    		+ "WHERE (l." + ColumnsAdded.COLUMNNAME_ECA14_Source_OrderLine_ID + " = ? "
    		+ "OR (l.Ref_OrderLine_ID = ? AND o." + ColumnsAdded.COLUMNNAME_ECA14_Source_Order_ID + " IS NOT NULL)) "
    		+ "AND o.DocStatus NOT IN('VO','RE') ";

    /**
     * Get sum of returned quantity for order line, in the UOM of the source line (QtyEntered)
     * @param sourceOrderLineId
     * @return
     */
    public static BigDecimal getReturnedQuantity(int sourceOrderLineId) {
    	BigDecimal quantity = DB.getSQLValueBDEx(null, RETURNED_QUANTITY_SQL, sourceOrderLineId, sourceOrderLineId);
    	return convertToLineUOM(new MOrderLine(Env.getCtx(), sourceOrderLineId, null), quantity);
    }

    /**
     * Get sum of returned quantity for order line excluding a return line, in the UOM of the source line (QtyEntered)
     * @param sourceOrderLineId
     * @param rmaLineId
     * @return
     */
    public static BigDecimal getReturnedQuantityExcludeRMA(int sourceOrderLineId, int rmaLineId) {
    	BigDecimal quantity = DB.getSQLValueBDEx(null, RETURNED_QUANTITY_SQL + "AND l.C_OrderLine_ID <> ?", sourceOrderLineId, sourceOrderLineId, rmaLineId);
    	return convertToLineUOM(new MOrderLine(Env.getCtx(), sourceOrderLineId, null), quantity);
    }

    /**
     * Convert a quantity in product UOM (QtyOrdered, QtyDelivered, QtyInvoiced) to the UOM of the source order line (QtyEntered)
     * @param sourceOrderLine
     * @param quantity
     * @return
     */
    private static BigDecimal convertToLineUOM(MOrderLine sourceOrderLine, BigDecimal quantity) {
    	quantity = Optional.ofNullable(quantity).orElse(Env.ZERO);
    	BigDecimal quantityOrdered = sourceOrderLine.getQtyOrdered();
    	BigDecimal quantityEntered = sourceOrderLine.getQtyEntered();
    	if (quantityOrdered != null && quantityOrdered.signum() != 0
    			&& quantityEntered != null && quantityEntered.compareTo(quantityOrdered) != 0) {
    		int precision = MUOM.getPrecision(sourceOrderLine.getCtx(), sourceOrderLine.getC_UOM_ID());
    		quantity = quantity.multiply(quantityEntered)
    			.divide(quantityOrdered, precision, RoundingMode.HALF_UP)
    		;
    	}
    	return quantity;
    }

    /**
     * Delete RMA Line
     * @param rmaLineId
     */
    public static void deleteRMALine(int rmaLineId) {
    	if(rmaLineId <= 0) {
			throw new AdempiereException("@M_RMALine_ID@ @NotFound@");
		}
		Trx.run(transactionName -> {
			MOrderLine rmaLine = new Query(Env.getCtx(), I_C_OrderLine.Table_Name, I_C_OrderLine.COLUMNNAME_C_OrderLine_ID + " = ?", transactionName)
					.setParameters(rmaLineId)
					.setClient_ID()
					.first();
			if(rmaLine != null
					&& rmaLine.getC_OrderLine_ID() > 0) {
				//	Validate processed Order
				if(rmaLine.isProcessed()) {
					throw new AdempiereException("@M_RMALine_ID@ @Processed@");
				}
				rmaLine.deleteEx(true);
			}
		});
    }

    /**
     * Delete RMA
     * @param rmaId
     */
    public static void deleteRMA(int rmaId) {
    	if(rmaId <= 0) {
			throw new AdempiereException("@M_RMA_ID@ @NotFound@");
		}
		Trx.run(transactionName -> {
			MOrder rmaLine = new Query(Env.getCtx(), I_C_Order.Table_Name, I_C_Order.COLUMNNAME_C_Order_ID + " = ?", transactionName)
					.setParameters(rmaId)
					.setClient_ID()
					.first();
			if(rmaLine != null
					&& rmaLine.getC_Order_ID() > 0) {
				//	Validate processed Order
				if(rmaLine.isProcessed()) {
					throw new AdempiereException("@M_RMA_ID@ @Processed@");
				}
				rmaLine.deleteEx(true);
			}
		});
	}

}
