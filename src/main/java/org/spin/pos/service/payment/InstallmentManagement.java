/************************************************************************************
 * Copyright (C) 2018-present E.R.P. Consultores y Asociados, C.A.                  *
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

import java.util.ArrayList;
import java.util.List;

import org.adempiere.exceptions.AdempiereException;
import org.compiere.model.MPayment;
import org.compiere.model.MTable;
import org.compiere.model.PO;
import org.compiere.model.Query;
import org.compiere.util.Env;
import org.spin.backend.grpc.pos.InstallmentOption;
import org.spin.backend.grpc.pos.ListInstallmentOptionsRequest;
import org.spin.backend.grpc.pos.ListInstallmentOptionsResponse;
import org.spin.service.grpc.util.value.TextManager;
import org.spin.store.model.MCPaymentMethod;

/**
 * Installments (Cuotas) of payment methods: the payment method allows to collect in installments
 * with the options of its installment group, and the payment keeps the chosen option.
 */
public class InstallmentManagement {

	/**	Installment Option table	*/
	public static final String TABLE_C_InstallmentOption = "C_InstallmentOption";
	/**	Columns	*/
	public static final String COLUMNNAME_C_InstallmentOption_ID = "C_InstallmentOption_ID";
	public static final String COLUMNNAME_C_InstallmentGroup_ID = "C_InstallmentGroup_ID";
	public static final String COLUMNNAME_IsAllowInstallments = "IsAllowInstallments";
	public static final String COLUMNNAME_Installments = "Installments";
	public static final String COLUMNNAME_InstallmentPlan = "InstallmentPlan";


	/**
	 * Payment method allows to collect in installments and has an installment group
	 * @param paymentMethod
	 * @return
	 */
	public static boolean isAllowInstallments(PO paymentMethod) {
		if (paymentMethod == null || paymentMethod.get_ID() <= 0) {
			return false;
		}
		if (paymentMethod.get_ColumnIndex(COLUMNNAME_IsAllowInstallments) < 0) {
			return false;
		}
		return paymentMethod.get_ValueAsBoolean(COLUMNNAME_IsAllowInstallments)
			&& paymentMethod.get_ValueAsInt(COLUMNNAME_C_InstallmentGroup_ID) > 0;
	}

	/**
	 * Installment group of payment method, only when it allows installments
	 * @param paymentMethod
	 * @return
	 */
	public static int getInstallmentGroupId(PO paymentMethod) {
		if (!isAllowInstallments(paymentMethod)) {
			return 0;
		}
		return paymentMethod.get_ValueAsInt(COLUMNNAME_C_InstallmentGroup_ID);
	}

	/**
	 * Installment option table exists on dictionary
	 * @return
	 */
	private static boolean isInstallmentOptionTableAvailable() {
		MTable table = MTable.get(Env.getCtx(), TABLE_C_InstallmentOption);
		return table != null && table.getAD_Table_ID() > 0;
	}

	/**
	 * Get installment option
	 * @param installmentOptionId
	 * @param transactionName
	 * @return null if not exists
	 */
	public static PO getInstallmentOption(int installmentOptionId, String transactionName) {
		if (installmentOptionId <= 0 || !isInstallmentOptionTableAvailable()) {
			return null;
		}
		return new Query(
			Env.getCtx(),
			TABLE_C_InstallmentOption,
			COLUMNNAME_C_InstallmentOption_ID + " = ?",
			transactionName
		)
			.setParameters(installmentOptionId)
			.setClient_ID()
			.first()
		;
	}

	/**
	 * Active installment options of payment method group, sorted by installments
	 * @param paymentMethodId
	 * @return
	 */
	public static List<PO> getInstallmentOptions(int paymentMethodId) {
		List<PO> options = new ArrayList<PO>();
		if (paymentMethodId <= 0 || !isInstallmentOptionTableAvailable()) {
			return options;
		}
		MCPaymentMethod paymentMethod = MCPaymentMethod.getById(Env.getCtx(), paymentMethodId, null);
		final int installmentGroupId = getInstallmentGroupId(paymentMethod);
		if (installmentGroupId <= 0) {
			return options;
		}
		return new Query(
			Env.getCtx(),
			TABLE_C_InstallmentOption,
			COLUMNNAME_C_InstallmentGroup_ID + " = ?",
			null
		)
			.setParameters(installmentGroupId)
			.setClient_ID()
			.setOnlyActiveRecords(true)
			.setOrderBy(COLUMNNAME_Installments + ", " + COLUMNNAME_InstallmentPlan + ", Value")
			.list()
		;
	}

	/**
	 * Validate the installment option against the payment method of payment and set it.
	 * Without option (zero) the payment is cleared and is collected in a single installment.
	 * @param payment
	 * @param installmentOptionId
	 * @param transactionName
	 */
	public static void setInstallmentOption(MPayment payment, int installmentOptionId, String transactionName) {
		if (payment.get_ColumnIndex(COLUMNNAME_C_InstallmentOption_ID) < 0) {
			if (installmentOptionId > 0) {
				throw new AdempiereException("@" + COLUMNNAME_C_InstallmentOption_ID + "@ @NotFound@");
			}
			return;
		}
		if (installmentOptionId <= 0) {
			payment.set_ValueOfColumn(COLUMNNAME_C_InstallmentOption_ID, null);
			return;
		}
		PO installmentOption = getInstallmentOption(installmentOptionId, transactionName);
		if (installmentOption == null || installmentOption.get_ID() <= 0 || !installmentOption.isActive()) {
			throw new AdempiereException("@" + COLUMNNAME_C_InstallmentOption_ID + "@ @NotFound@");
		}
		MCPaymentMethod paymentMethod = MCPaymentMethod.getById(Env.getCtx(), payment.getC_PaymentMethod_ID(), transactionName);
		if (!isAllowInstallments(paymentMethod)) {
			throw new AdempiereException("@" + COLUMNNAME_C_InstallmentOption_ID + "@ @NotValid@ (@C_PaymentMethod_ID@ " + TextManager.getValidString(paymentMethod == null ? null : paymentMethod.getName()) + ")");
		}
		if (installmentOption.get_ValueAsInt(COLUMNNAME_C_InstallmentGroup_ID) != getInstallmentGroupId(paymentMethod)) {
			throw new AdempiereException("@" + COLUMNNAME_C_InstallmentOption_ID + "@ @NotValid@");
		}
		payment.set_ValueOfColumn(COLUMNNAME_C_InstallmentOption_ID, installmentOption.get_ID());
	}


	/**
	 * Convert installment option to gRPC stub
	 * @param installmentOption
	 * @return
	 */
	public static InstallmentOption.Builder convertInstallmentOption(PO installmentOption) {
		InstallmentOption.Builder builder = InstallmentOption.newBuilder();
		if (installmentOption == null || installmentOption.get_ID() <= 0) {
			return builder;
		}
		builder
			.setId(
				installmentOption.get_ID()
			)
			.setValue(
				TextManager.getValidString(
					installmentOption.get_ValueAsString("Value")
				)
			)
			.setName(
				TextManager.getValidString(
					installmentOption.get_ValueAsString("Name")
				)
			)
			.setInstallments(
				installmentOption.get_ValueAsInt(COLUMNNAME_Installments)
			)
			.setInstallmentPlan(
				installmentOption.get_ValueAsInt(COLUMNNAME_InstallmentPlan)
			)
			.setInstallmentGroupId(
				installmentOption.get_ValueAsInt(COLUMNNAME_C_InstallmentGroup_ID)
			)
		;
		return builder;
	}

	/**
	 * Convert installment option of payment
	 * @param payment
	 * @return
	 */
	public static InstallmentOption.Builder convertInstallmentOption(MPayment payment) {
		if (payment == null || payment.get_ColumnIndex(COLUMNNAME_C_InstallmentOption_ID) < 0) {
			return InstallmentOption.newBuilder();
		}
		return convertInstallmentOption(
			getInstallmentOption(
				payment.get_ValueAsInt(COLUMNNAME_C_InstallmentOption_ID),
				payment.get_TrxName()
			)
		);
	}


	/**
	 * List installment options of payment method
	 * @param request
	 * @return
	 */
	public static ListInstallmentOptionsResponse.Builder listInstallmentOptions(ListInstallmentOptionsRequest request) {
		if (request.getPaymentMethodId() <= 0) {
			throw new AdempiereException("@FillMandatory@ @C_PaymentMethod_ID@");
		}
		ListInstallmentOptionsResponse.Builder builderList = ListInstallmentOptionsResponse.newBuilder();
		List<PO> options = getInstallmentOptions(request.getPaymentMethodId());
		options.forEach(option -> {
			builderList.addInstallmentOptions(
				convertInstallmentOption(option)
			);
		});
		builderList.setRecordCount(options.size());
		return builderList;
	}

}
